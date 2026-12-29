// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.time.Instant;
import java.util.List;

public final class UiRows {

    private UiRows() {
    }

    public record RealmRow(long id, String serverUrl, String name) {
    }

    public record CheckRun(long id, Instant startedAt, Instant finishedAt, String outcome, Long snapshotId, String hash,
            String errorMessage) {

        public boolean running() {
            return outcome == null;
        }
    }

    public record Snapshot(long id, Instant capturedAt, String hash) {
    }

    public record SnapshotCounts(int snapshots, Snapshot baseline, int changes) {
    }

    public record ProblemCounts(int danger, int warning) {

        public int total() {
            return danger + warning;
        }
    }

    public record ChangesToday(int count, Instant latest) {
    }

    public record ProblemLink(long id, String severity, String title, String state, String resolution) {
    }

    public record Problem(long id, String ruleId, String subjectKey, String severity, String title, String explanation,
            String suggestedFix, String state, String resolution, String resolvedReason, Long openedChangeId,
            Long openedSnapshotId, Long openedCanaryRunId, Instant openedAt, Long resolvedChangeId,
            Long resolvedSnapshotId, Long resolvedCanaryRunId, Instant resolvedAt, Instant acceptedAt, String acceptedBy,
            String acceptedReason) {

        public boolean open() {
            return "open".equals(state);
        }

        public boolean canary() {
            return openedChangeId == null && openedCanaryRunId != null;
        }
    }

    public record ChangeSummary(long id, Instant detectedAt, long previousSnapshotId, long newSnapshotId,
            String firstSentence, int itemCount, boolean format, boolean permission, String who, boolean analysed,
            String analysisError, int analysisAttempts, List<ProblemLink> opened, List<ProblemLink> fixed) {
    }

    public record WhoEvent(String who, String event) {
    }

    public record ChangeItem(long id, long changeId, int seq, String category, String operation, String sentence,
            String unknownWho, List<WhoEvent> events, List<ProblemLink> problems) {
    }

    public record ChangeDetail(long id, Instant detectedAt, Snapshot previous, Snapshot current, String previousContent,
            String currentContent, String adminEvents, String analysisNote, boolean analysed, String analysisError,
            int analysisAttempts, List<ChangeItem> items, List<ProblemLink> opened, List<ProblemLink> fixed,
            List<CanaryRun> canaryRuns) {

        public boolean formatChange() {
            return items.stream().anyMatch(item -> "format".equals(item.category()));
        }
    }

    public record CanaryRun(long id, String clientId, Instant startedAt, Instant finishedAt, String trigger, String outcome,
            String errorKind, String errorMessage, Long lifetimeSeconds, Long likelyChangeId, List<String> failures,
            List<ProblemLink> opened) {
    }

    public record CanaryRuns(List<CanaryRun> runs, int total) {
    }

    public record Notification(long id, String channel, String kind, String status, int attempts, Instant nextAttemptAt,
            Instant lastAttemptAt, String lastError, Instant sentAt, String subject, String body) {
    }

    public record ChannelStats(String channel, int sent, int pending, int failed) {
    }

    public record ProblemFilterCounts(int open, int resolved, int accepted) {

        public int all() {
            return open + resolved + accepted;
        }
    }

    public record ProblemPage(List<Problem> problems, int total) {
    }

    public record ChangePage(List<ChangeSummary> changes, int total) {
    }

    public record ProblemDetail(Problem problem, List<ChangeItem> causes, ChangeSummary openedBy, List<String> otherItems,
            ChangeSummary fixedBy, CanaryRun openingRun, ChangeSummary likelyCause, List<String> likelyCauseWho,
            CanaryRuns runs, Long replacedBy, List<Long> replaces, List<ProblemLink> earlier,
            List<Notification> notifications) {
    }
}
