// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.problem;

import static com.canarealm.core.snapshot.RealmDocument.NOT_VISIBLE;

import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.rules.Moved;
import com.canarealm.core.rules.Resolution;
import com.canarealm.core.rules.Rule;
import com.canarealm.core.rules.RuleInput;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public final class ProblemTracker {

    private final Map<String, Rule> rules = new LinkedHashMap<>();

    public ProblemTracker(List<Rule> rules) {
        for (Rule rule : rules) {
            if (this.rules.putIfAbsent(rule.id(), rule) != null) {
                throw new IllegalArgumentException("two rules have the id " + rule.id());
            }
        }
    }

    public TrackResult track(List<OpenProblem> open, List<Finding> findings, RuleInput input) {
        List<String> notes = new ArrayList<>();
        Set<String> hidden = new HashSet<>();
        input.current().path(NOT_VISIBLE).forEach(section -> hidden.add(section.asString()));
        List<OpenProblem> moved = new ArrayList<>();
        List<OpenProblem> problems = move(open, input, moved, notes);

        List<Closing> resolved = new ArrayList<>();
        Map<String, Closing> gone = new LinkedHashMap<>();
        Map<String, OpenProblem> stillOpen = new LinkedHashMap<>();
        List<Finding> followUps = new ArrayList<>();
        for (OpenProblem problem : problems) {
            Rule rule = rules.get(problem.ruleId());
            Resolution resolution = evaluate(rule, problem.subjectKey(), problem.resolveData(), input, hidden, notes,
                    "problem " + problem.id());
            switch (resolution.outcome()) {
                case FIXED -> {
                    resolved.add(new Closing(problem, resolution.reason()));
                    followUps.addAll(resolution.followUps());
                }
                case GONE -> gone.put(problem.key(), new Closing(problem, resolution.reason()));
                default -> stillOpen.put(problem.key(), problem);
            }
        }
        Set<String> fixedKeys = new HashSet<>();
        resolved.forEach(closing -> fixedKeys.add(closing.problem().key()));

        Map<String, Finding> opened = new LinkedHashMap<>();
        Map<String, List<OpenProblem>> replaces = new LinkedHashMap<>();
        for (Finding finding : findings) {
            Rule rule = rules.get(finding.ruleId());
            if (rule == null || fixedKeys.contains(finding.key())) {
                continue;
            }
            Resolution already = evaluate(rule, finding.subjectKey(), finding.resolveData(), input, hidden, notes,
                    "a finding of " + finding.subjectKey());
            if (already.closes()) {
                continue;
            }
            Finding candidate = finding;
            OpenProblem earlier = stillOpen.containsKey(finding.key()) ? stillOpen.get(finding.key())
                    : gone.containsKey(finding.key()) ? gone.get(finding.key()).problem() : null;
            if (earlier != null && !opened.containsKey(finding.key())) {
                candidate = replacing(rule, finding, earlier, input, notes);
                replaces.computeIfAbsent(finding.key(), ignored -> new ArrayList<>()).add(earlier);
            }
            opened.merge(finding.key(), candidate, Finding::withCausesOf);
        }
        List<Closing> replaced = new ArrayList<>();
        replaces.forEach((key, earlier) -> earlier.forEach(problem -> {
            stillOpen.remove(problem.key());
            gone.remove(problem.key());
            replaced.add(new Closing(problem, "replaced by a newer problem: " + opened.get(key).title()));
        }));
        for (Closing closing : gone.values()) {
            Finding cover = covering(opened.values(), closing.problem());
            if (cover == null) {
                resolved.add(closing);
            } else {
                replaced.add(new Closing(closing.problem(), closing.reason() + "; replaced by: " + cover.title()));
                replaces.computeIfAbsent(cover.key(), ignored -> new ArrayList<>()).add(closing.problem());
            }
        }
        for (Finding followUp : followUps) {
            if (!stillOpen.containsKey(followUp.key()) && !opened.containsKey(followUp.key())
                    && rules.containsKey(followUp.ruleId())) {
                opened.put(followUp.key(), followUp);
            }
        }
        List<Opening> openings = new ArrayList<>();
        opened.forEach((key, finding) -> openings.add(new Opening(finding, replaces.getOrDefault(key, List.of()))));
        return new TrackResult(resolved, replaced, openings, List.copyOf(stillOpen.values()), moved, notes);
    }

    private List<OpenProblem> move(List<OpenProblem> open, RuleInput input, List<OpenProblem> moved, List<String> notes) {
        if (input.renames().isEmpty()) {
            return open;
        }
        Set<String> keys = new HashSet<>();
        open.forEach(problem -> keys.add(problem.key()));
        List<OpenProblem> problems = new ArrayList<>();
        for (OpenProblem problem : open) {
            Rule rule = rules.get(problem.ruleId());
            OpenProblem current = problem;
            if (rule != null) {
                try {
                    Optional<Moved> target = rule.moved(problem.subjectKey(), problem.resolveData(), input.renames());
                    if (target.isPresent() && keys.add(problem.ruleId() + " " + target.get().subjectKey())) {
                        current = problem.movedTo(target.get().subjectKey(), target.get().resolveData());
                        moved.add(current);
                    }
                } catch (RuntimeException e) {
                    notes.add("rule " + rule.id() + " could not follow a rename for problem " + problem.id() + ": "
                            + message(e));
                }
            }
            problems.add(current);
        }
        return problems;
    }

    private static Resolution evaluate(Rule rule, String subjectKey, JsonNode resolveData, RuleInput input,
            Set<String> hidden, List<String> notes, String what) {
        if (rule == null) {
            return Resolution.unknown("the rule is not loaded");
        }
        for (String section : rule.sections()) {
            if (hidden.contains(section)) {
                return Resolution.unknown("the section " + section + " cannot be read");
            }
        }
        try {
            Resolution resolution = rule.resolve(subjectKey, resolveData, input);
            return resolution == null ? Resolution.open() : resolution;
        } catch (RuntimeException e) {
            notes.add("rule " + rule.id() + " could not check " + what + ": " + message(e));
            return Resolution.unknown(message(e));
        }
    }

    private static Finding replacing(Rule rule, Finding finding, OpenProblem earlier, RuleInput input,
            List<String> notes) {
        try {
            Finding replacement = rule.replacing(finding, earlier.resolveData(), input);
            if (replacement != null && replacement.key().equals(finding.key())) {
                return replacement;
            }
        } catch (RuntimeException e) {
            notes.add("rule " + rule.id() + " could not merge problem " + earlier.id() + " into its replacement: "
                    + message(e));
        }
        return finding.withResolveData(rule.carryOver(earlier.resolveData(), finding.resolveData()));
    }

    private static Finding covering(Iterable<Finding> findings, OpenProblem problem) {
        for (Finding finding : findings) {
            for (Difference cause : finding.causes()) {
                if (cause.element() || cause.kind() != DifferenceKind.REMOVED) {
                    continue;
                }
                for (String pointer : problem.causePaths()) {
                    if (CanonicalPath.startsWith(CanonicalPath.segments(pointer), cause.path())) {
                        return finding;
                    }
                }
            }
        }
        return null;
    }

    private static String message(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
