// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.events.AttributedItem;
import com.canarealm.core.events.WhoLine;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AlertRenderer {

    public static final int MAX_SUBJECT_LENGTH = 900;

    public static final int MAX_OTHER_ITEMS = 10;

    private static final String WHO_PREFIX = "Who: ";

    public Alert opened(Finding finding, AlertContext context) {
        return opened(finding, context, List.of());
    }

    public Alert opened(Finding finding, AlertContext context, List<OpenProblem> replaces) {
        String subject = subject(finding.severity().name(), context.realm(), finding.title());
        List<AttributedItem> causes = new ArrayList<>();
        List<AttributedItem> others = new ArrayList<>();
        for (AttributedItem item : context.items()) {
            (causedBy(item, finding.causes()) ? causes : others).add(item);
        }
        StringBuilder body = new StringBuilder();
        body.append(finding.severity().name()).append(": ").append(finding.title()).append("\n\n");
        header(body, context, "Detected");
        body.append("Rule: ").append(finding.ruleId()).append('\n');
        for (OpenProblem earlier : replaces) {
            body.append("Replaces: problem ").append(earlier.id()).append(", opened ")
                    .append(WhoLine.TIME.format(earlier.openedAt())).append(" (change ").append(earlier.openedChangeId())
                    .append("): ").append(earlier.title()).append('\n');
        }
        body.append('\n');
        section(body, "What changed", causes);
        body.append("Why it matters\n").append(finding.explanation()).append("\n\n");
        body.append("How to fix\n").append(finding.suggestedFix()).append("\n\n");
        if (!others.isEmpty()) {
            section(body, "Other changes in the same snapshot", others);
        }
        footer(body, Alert.PROBLEM_ID, finding.ruleId(), finding.subjectKey());
        String note = replaces.isEmpty() ? null : "Replaces problem " + replaces.getFirst().id() + ": "
                + replaces.getFirst().title();
        ChatSummary chat = new ChatSummary(finding.severity().name(), context.realm(), finding.title(), "What changed",
                sentences(causes), finding.explanation(), null, who(causes), finding.suggestedFix(), note,
                finding.ruleId(), 0, context.detectedAt());
        return new Alert(NotificationKind.OPENED, subject, body.toString(), chat);
    }

    public Alert resolved(OpenProblem problem, AlertContext context) {
        return resolved(problem, context, null);
    }

    public Alert resolved(OpenProblem problem, AlertContext context, String reason) {
        String subject = subject("FIXED", context.realm(), problem.title());
        List<AttributedItem> related = new ArrayList<>();
        List<AttributedItem> others = new ArrayList<>();
        for (AttributedItem item : context.items()) {
            (relatedTo(item, problem.causePaths()) ? related : others).add(item);
        }
        if (related.isEmpty()) {
            related = others;
            others = List.of();
        }
        StringBuilder body = new StringBuilder();
        body.append("FIXED: ").append(problem.title()).append("\n\n");
        header(body, context, "Fixed");
        body.append("Opened: ").append(WhoLine.TIME.format(problem.openedAt())).append(", snapshot ")
                .append(problem.openedSnapshotId()).append(", change ").append(problem.openedChangeId()).append('\n');
        body.append("Rule: ").append(problem.ruleId()).append(", severity was ").append(problem.severity().name())
                .append("\n\n");
        body.append("Snapshot ").append(context.snapshotId())
                .append(" no longer has the configuration that opened this problem.");
        if (reason != null && !reason.isBlank()) {
            body.append(" Closed because ").append(Names.oneLine(reason)).append('.');
        }
        body.append("\n\n");
        section(body, "What changed", related);
        if (!others.isEmpty()) {
            section(body, "Other changes in the same snapshot", others);
        }
        footer(body, String.valueOf(problem.id()), problem.ruleId(), problem.subjectKey());
        String note = reason == null || reason.isBlank() ? "Snapshot " + context.snapshotId()
                + " no longer has the configuration that opened this problem." : "Closed because " + Names.oneLine(reason) + ".";
        ChatSummary chat = new ChatSummary("FIXED", context.realm(), problem.title(), "What changed", sentences(related),
                null, null, who(related), null, note, problem.ruleId(), problem.id(), context.detectedAt());
        return new Alert(NotificationKind.RESOLVED, subject, body.toString(), chat);
    }

    public Alert closed(ClosedProblem problem) {
        String label = problem.resolution() == null || problem.resolution().isBlank() ? "CLOSED"
                : problem.resolution().strip().toUpperCase(Locale.ROOT);
        String subject = subject(label, problem.realm(), problem.title());
        String because = problem.reason() == null || problem.reason().isBlank()
                ? "The problem was closed as " + label.toLowerCase(Locale.ROOT) + "."
                : "Closed because " + Names.oneLine(problem.reason()) + ".";
        StringBuilder body = new StringBuilder();
        body.append(label).append(": ").append(problem.title()).append("\n\n");
        body.append("Realm: ").append(problem.realm()).append('\n');
        if (problem.closedAt() != null) {
            body.append("Closed: ").append(WhoLine.TIME.format(problem.closedAt())).append('\n');
        }
        body.append("Rule: ").append(problem.ruleId()).append(", severity was ").append(problem.severity().name())
                .append("\n\n");
        body.append(because).append("\n\n");
        footer(body, String.valueOf(problem.problemId()), problem.ruleId(), problem.subjectKey());
        ChatSummary chat = new ChatSummary(label, problem.realm(), problem.title(), "What changed", List.of(), null, null,
                null, null, because, problem.ruleId(), problem.problemId(), problem.closedAt());
        return new Alert(NotificationKind.RESOLVED, subject, body.toString(), chat);
    }

    public static String who(List<AttributedItem> items) {
        for (AttributedItem item : items) {
            for (String line : item.whoLines()) {
                if (line.startsWith(WHO_PREFIX)) {
                    return line.substring(WHO_PREFIX.length());
                }
            }
        }
        return null;
    }

    private static List<String> sentences(List<AttributedItem> items) {
        return items.stream().map(item -> item.item().sentence()).toList();
    }

    private static String subject(String label, String realm, String title) {
        return Names.truncate(Names.oneLine(label + " realm " + realm + ": " + title), MAX_SUBJECT_LENGTH);
    }

    private static void header(StringBuilder body, AlertContext context, String label) {
        body.append("Realm: ").append(context.realm()).append(" at ").append(context.serverUrl()).append('\n');
        body.append(label).append(": ").append(WhoLine.TIME.format(context.detectedAt())).append(", snapshot ")
                .append(context.snapshotId()).append(" (previous snapshot ").append(context.previousSnapshotId())
                .append("), change ").append(context.changeId()).append('\n');
    }

    private static void section(StringBuilder body, String title, List<AttributedItem> items) {
        body.append(title).append('\n');
        if (items.isEmpty()) {
            body.append("- (no item of this change)\n");
        }
        int shown = Math.min(items.size(), MAX_OTHER_ITEMS);
        for (int i = 0; i < shown; i++) {
            AttributedItem item = items.get(i);
            body.append("- ").append(item.item().sentence()).append('\n');
            for (String who : item.whoLines()) {
                body.append("  ").append(who).append('\n');
            }
        }
        if (items.size() > shown) {
            body.append("- and ").append(items.size() - shown).append(" more changes\n");
        }
        body.append('\n');
    }

    private static void footer(StringBuilder body, String problemId, String ruleId, String subjectKey) {
        body.append("-- \n").append(CanarealmVersion.displayName()).append(", problem ").append(problemId)
                .append(", rule ").append(ruleId).append(", subject ").append(subjectKey).append('\n');
    }

    private static boolean causedBy(AttributedItem item, List<Difference> causes) {
        for (Difference cause : causes) {
            if (item.item().contains(cause)) {
                return true;
            }
        }
        return false;
    }

    private static boolean relatedTo(AttributedItem item, List<String> causePaths) {
        List<String> path = item.item().path();
        for (String pointer : causePaths) {
            List<String> cause = CanonicalPath.segments(pointer);
            if (CanonicalPath.startsWith(path, cause) || CanonicalPath.startsWith(cause, path)) {
                return true;
            }
        }
        return false;
    }
}
