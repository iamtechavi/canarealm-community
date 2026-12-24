// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.time.Duration;
import java.time.Instant;

public record CheckResult(
        CheckOutcome outcome,
        Long checkRunId,
        Instant startedAt,
        Instant finishedAt,
        Long snapshotId,
        Long previousSnapshotId,
        Long changeId,
        String hash,
        String errorMessage,
        String analysis) {

    static CheckResult unchanged(long checkRunId, Instant startedAt, Instant finishedAt, StoredSnapshot latest) {
        return new CheckResult(CheckOutcome.UNCHANGED, checkRunId, startedAt, finishedAt, latest.id(), latest.id(),
                null, latest.hash(), null, null);
    }

    static CheckResult changed(long checkRunId, Instant startedAt, Instant finishedAt, SavedSnapshot saved,
            Long previousSnapshotId, String hash, String analysis) {
        return new CheckResult(CheckOutcome.CHANGED, checkRunId, startedAt, finishedAt, saved.snapshotId(),
                previousSnapshotId, saved.changeId(), hash, null, analysis);
    }

    static CheckResult failed(Long checkRunId, Instant startedAt, Instant finishedAt, String errorMessage) {
        return new CheckResult(CheckOutcome.FAILED, checkRunId, startedAt, finishedAt, null, null, null, null,
                errorMessage, null);
    }

    CheckResult withEarlierAnalysis(String earlier) {
        if (earlier == null || earlier.isBlank()) {
            return this;
        }
        String combined = analysis == null ? earlier : earlier + "; " + analysis;
        return new CheckResult(outcome, checkRunId, startedAt, finishedAt, snapshotId, previousSnapshotId, changeId, hash,
                errorMessage, combined);
    }

    public Duration duration() {
        return Duration.between(startedAt, finishedAt);
    }

    public boolean firstSnapshot() {
        return outcome == CheckOutcome.CHANGED && previousSnapshotId == null;
    }
}
