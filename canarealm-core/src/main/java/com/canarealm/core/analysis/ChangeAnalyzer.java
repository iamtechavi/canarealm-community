// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.alert.Alert;
import com.canarealm.core.alert.AlertContext;
import com.canarealm.core.alert.AlertRenderer;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.describe.ChangeDescriber;
import com.canarealm.core.describe.ChangeItem;
import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.diff.Diff;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceCategory;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.events.AdminEvent;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.events.AttributedItem;
import com.canarealm.core.events.EventMatcher;
import com.canarealm.core.events.EventReadStatus;
import com.canarealm.core.events.EventWindow;
import com.canarealm.core.events.WhoLine;
import com.canarealm.core.events.WhoStatus;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.problem.Closing;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.problem.Opening;
import com.canarealm.core.problem.ProblemTracker;
import com.canarealm.core.problem.TrackResult;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.rules.Rule;
import com.canarealm.core.rules.RuleInput;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.ChangeListener;
import com.canarealm.core.snapshot.RealmDocument;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.SecretRedactor;
import com.canarealm.core.snapshot.StoredChange;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

public final class ChangeAnalyzer implements ChangeListener {

    public static final Duration EVENTS_BEFORE = Duration.ofSeconds(30);

    public static final Duration EVENTS_AFTER = Duration.ofSeconds(5);

    public static final int MAX_ATTEMPTS = 5;

    private static final int MAX_NOTE_LENGTH = 2000;

    private final KeycloakTarget target;
    private final AdminEventReader events;
    private final AnalysisStore store;
    private final List<Rule> rules;
    private final ProblemTracker tracker;
    private final Set<String> channels;
    private final Clock clock;
    private final Set<Long> acceptedProblems;
    private final SecretRedactor redactor;
    private final FixNotes fixNotes;
    private final ChangeDescriber describer = new ChangeDescriber();
    private final EventMatcher matcher = new EventMatcher();
    private final AlertRenderer renderer = new AlertRenderer();

    public ChangeAnalyzer(KeycloakTarget target, AdminEventReader events, AnalysisStore store, List<Rule> rules,
            Set<String> channels, Clock clock) {
        this(target, events, store, rules, channels, clock, Set.of());
    }

    public ChangeAnalyzer(KeycloakTarget target, AdminEventReader events, AnalysisStore store, List<Rule> rules,
            Set<String> channels, Clock clock, Set<Long> acceptedProblems) {
        this(target, events, store, rules, channels, clock, acceptedProblems, FixNotes.NONE);
    }

    public ChangeAnalyzer(KeycloakTarget target, AdminEventReader events, AnalysisStore store, List<Rule> rules,
            Set<String> channels, Clock clock, Set<Long> acceptedProblems, FixNotes fixNotes) {
        this.target = target;
        this.events = events;
        this.store = store;
        this.rules = List.copyOf(rules);
        this.tracker = new ProblemTracker(this.rules);
        this.channels = Set.copyOf(channels);
        this.clock = clock;
        this.acceptedProblems = new TreeSet<>(acceptedProblems);
        this.redactor = new SecretRedactor(List.of(target.reader().clientSecret(), target.canary().clientSecret()));
        this.fixNotes = fixNotes == null ? FixNotes.NONE : fixNotes;
    }

    @Override
    public String changeStored(StoredChange change) {
        try {
            store.saveResourceIndex(change.snapshotId(), change.index());
            if (change.firstSnapshot()) {
                return null;
            }
            Optional<Long> waiting = store.pendingChanges(change.realmId(), MAX_ATTEMPTS).stream()
                    .filter(id -> id < change.changeId()).findFirst();
            if (waiting.isPresent()) {
                return "analysis postponed: change " + waiting.get() + " is not analysed yet; both are analysed at the"
                        + " next check";
            }
            return analyze(change).summary();
        } catch (RuntimeException e) {
            return failed(change.changeId(), e, "analysis failed");
        }
    }

    @Override
    public String pending(long realmId) {
        List<String> results = new ArrayList<>();
        try {
            if (!acceptedProblems.isEmpty()) {
                List<Long> accepted = store.acceptProblems(realmId, acceptedProblems, now());
                if (!accepted.isEmpty()) {
                    results.add("problems accepted and closed: " + accepted);
                }
            }
            for (long changeId : store.pendingChanges(realmId, MAX_ATTEMPTS)) {
                Optional<StoredChange> change = store.storedChange(changeId);
                if (change.isEmpty()) {
                    continue;
                }
                try {
                    results.add("change " + changeId + " analysed again: " + analyze(change.get()).summary());
                } catch (RuntimeException e) {
                    results.add(failed(changeId, e, "analysis failed again for change " + changeId));
                    break;
                }
            }
        } catch (RuntimeException e) {
            results.add("analysis failed: the pending analyses could not be read: " + redact(e));
        }
        return results.isEmpty() ? null : String.join("; ", results);
    }

    private String failed(Long changeId, RuntimeException e, String label) {
        String message = redact(e);
        if (changeId == null) {
            return label + ": " + message;
        }
        try {
            int attempts = store.analysisFailed(changeId, now(), message);
            return label + (attempts >= MAX_ATTEMPTS
                    ? " and was given up after " + attempts + " attempts: "
                    : " (attempt " + attempts + " of " + MAX_ATTEMPTS + ", retried at the next check): ") + message;
        } catch (RuntimeException ignored) {
            return label + ": " + message + "; the failure could not be recorded either, so it is retried at the next check";
        }
    }

    public ChangeAnalysis analyze(StoredChange change) {
        JsonNode previous = CanonicalJson.parse(change.previousContent());
        JsonNode current = CanonicalJson.parse(change.content());
        List<String> notes = new ArrayList<>();
        if (!previous.path(RealmDocument.FORMAT).equals(current.path(RealmDocument.FORMAT))) {
            Diff diff = CanonicalDiff.compare(previous, current);
            notes.add("the snapshot format changed from " + diff.previousFormat() + " to " + diff.currentFormat()
                    + "; this snapshot is the new baseline and no rules were run");
            ChangeAnalysis analysis = new ChangeAnalysis(change.realmId(), change.changeId(), change.snapshotId(), now(),
                    EventReadStatus.SKIPPED, note(notes),
                    attribute(describer.describe(diff, previous, current), Lookup.skipped(), ResourceIndex.empty()),
                    List.of(), List.of());
            store.save(analysis);
            return analysis;
        }
        ResourceIndex previousIndex = store.resourceIndex(change.previous().id());
        ResourceIndex index = change.index().withFallback(previousIndex);
        Renames renames = Renames.detect(previousIndex, change.index(), previous, current);
        JsonNode base = renames.rewrite(previous);
        Diff diff = CanonicalDiff.compare(base, current);
        List<ChangeItem> items = describer.describe(diff, base, current);
        Lookup lookup = lookUp(change, previous, current, items, notes);
        List<AttributedItem> attributed = attribute(items, lookup, index);
        RuleInput input = new RuleInput(base, current, diff, renames);
        List<Finding> findings = findings(input, notes);
        TrackResult tracked = tracker.track(store.openProblems(change.realmId()), findings, input);
        tracked.notes().forEach(note -> notes.add(redactor.redact(note)));
        AlertContext context = new AlertContext(target.realm(), target.url(), change.changeId(), change.snapshotId(),
                change.previous().id(), change.capturedAt(), attributed);
        List<NewProblem> opened = new ArrayList<>();
        for (Opening opening : tracked.opened()) {
            Finding finding = opening.finding();
            opened.add(new NewProblem(finding, seqs(finding, attributed),
                    queue(renderer.opened(finding, context, opening.replaces())),
                    opening.replaces().stream().map(OpenProblem::id).toList()));
        }
        List<ResolvedProblem> resolved = new ArrayList<>();
        for (Closing closing : tracked.resolved()) {
            String reason = reason(change, closing);
            resolved.add(new ResolvedProblem(closing.problem(), ResolvedProblem.Kind.FIXED, reason,
                    queue(renderer.resolved(closing.problem(), context, reason))));
        }
        for (Closing closing : tracked.replaced()) {
            resolved.add(new ResolvedProblem(closing.problem(), ResolvedProblem.Kind.REPLACED, closing.reason(), List.of()));
        }
        ChangeAnalysis analysis = new ChangeAnalysis(change.realmId(), change.changeId(), change.snapshotId(), now(),
                lookup.status(), note(notes), attributed, resolved, opened, tracked.moved());
        store.save(analysis);
        return analysis;
    }

    private String reason(StoredChange change, Closing closing) {
        Optional<String> note;
        try {
            note = fixNotes.note(change, closing.problem()).filter(text -> !text.isBlank()).map(Names::oneLine);
        } catch (RuntimeException e) {
            note = Optional.empty();
        }
        if (note.isEmpty()) {
            return closing.reason();
        }
        String rule = closing.reason();
        return rule == null || rule.isBlank() ? note.get() : note.get() + "; " + rule;
    }

    private Lookup lookUp(StoredChange change, JsonNode previous, JsonNode current, List<ChangeItem> items,
            List<String> notes) {
        if (items.stream().noneMatch(item -> item.category() == DifferenceCategory.REALM)) {
            return Lookup.skipped();
        }
        boolean onNow = adminEventsOn(current);
        boolean onBefore = adminEventsOn(previous);
        if (!onNow && !onBefore) {
            return new Lookup(EventReadStatus.OFF, null, null, false, false);
        }
        Instant start = store.lastSuccessfulCheckStart(change.realmId(), change.checkRunId())
                .orElse(change.previous().capturedAt());
        try {
            EventWindow window = events.read(start.minus(EVENTS_BEFORE), change.capturedAt().plus(EVENTS_AFTER));
            if (window.truncated()) {
                notes.add("more than " + AdminEventReader.MAX_EVENTS + " admin events in the window; only the newest "
                        + AdminEventReader.MAX_EVENTS + " were read");
            }
            return new Lookup(EventReadStatus.READ, window, start, onNow, onBefore);
        } catch (KeycloakAccessDeniedException e) {
            return new Lookup(EventReadStatus.DENIED, null, null, onNow, onBefore);
        } catch (RuntimeException e) {
            notes.add("admin events could not be read: " + redact(e));
            return new Lookup(EventReadStatus.FAILED, null, null, onNow, onBefore);
        }
    }

    private List<AttributedItem> attribute(List<ChangeItem> items, Lookup lookup, ResourceIndex index) {
        List<List<AdminEvent>> recent = List.of();
        List<List<AdminEvent>> wide = List.of();
        if (lookup.window() != null) {
            recent = matcher.match(items, lookup.window().since(lookup.start()), index);
            wide = matcher.match(items, lookup.window().events(), index);
        }
        List<AttributedItem> attributed = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            ChangeItem item = items.get(i);
            int seq = i + 1;
            if (item.category() != DifferenceCategory.REALM || lookup.status() == EventReadStatus.SKIPPED) {
                attributed.add(new AttributedItem(seq, item, WhoStatus.NOT_APPLICABLE, List.of(), List.of()));
                continue;
            }
            WhoStatus who = switch (lookup.status()) {
                case OFF -> WhoStatus.EVENTS_OFF;
                case DENIED -> WhoStatus.NOT_READABLE;
                case FAILED -> WhoStatus.FAILED;
                default -> null;
            };
            if (who != null) {
                attributed.add(new AttributedItem(seq, item, who, List.of(), List.of(who.unknownText())));
                continue;
            }
            List<AdminEvent> matched = recent.get(i).isEmpty() ? wide.get(i) : recent.get(i);
            if (matched.isEmpty()) {
                WhoStatus none = !lookup.onBefore() ? WhoStatus.EVENTS_WERE_OFF
                        : lookup.onNow() ? WhoStatus.NOT_FOUND : WhoStatus.EVENTS_OFF;
                attributed.add(new AttributedItem(seq, item, none, List.of(), List.of(none.unknownText())));
            } else {
                List<String> lines = new ArrayList<>();
                matched.forEach(event -> lines.addAll(WhoLine.lines(event, index)));
                attributed.add(new AttributedItem(seq, item, WhoStatus.FOUND, matched, lines));
            }
        }
        return attributed;
    }

    private List<Finding> findings(RuleInput input, List<String> notes) {
        List<Finding> findings = new ArrayList<>();
        for (Rule rule : rules) {
            try {
                findings.addAll(rule.findings(input));
            } catch (RuntimeException e) {
                notes.add("rule " + rule.id() + " failed: " + redact(e));
            }
        }
        return findings;
    }

    private static List<Integer> seqs(Finding finding, List<AttributedItem> items) {
        List<Integer> seqs = new ArrayList<>();
        for (AttributedItem item : items) {
            for (Difference cause : finding.causes()) {
                if (item.item().contains(cause)) {
                    seqs.add(item.seq());
                    break;
                }
            }
        }
        return seqs;
    }

    private List<QueuedNotification> queue(Alert alert) {
        return channels.stream().sorted().map(channel -> new QueuedNotification(channel, alert)).toList();
    }

    private static boolean adminEventsOn(JsonNode document) {
        return document.path(RealmDocument.REALM).path("adminEventsEnabled").asBoolean(false);
    }

    private static String note(List<String> notes) {
        return notes.isEmpty() ? null : Names.truncate(String.join("; ", notes), MAX_NOTE_LENGTH);
    }

    private String redact(RuntimeException e) {
        String message = e.getMessage();
        return redactor.redact(message == null || message.isBlank() ? e.getClass().getSimpleName() : message);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private record Lookup(EventReadStatus status, EventWindow window, Instant start, boolean onNow, boolean onBefore) {

        static Lookup skipped() {
            return new Lookup(EventReadStatus.SKIPPED, null, null, false, true);
        }
    }
}
