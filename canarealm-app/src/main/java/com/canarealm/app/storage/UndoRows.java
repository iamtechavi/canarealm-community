// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.time.Instant;
import java.util.List;

public final class UndoRows {

    public static final String RUNNING = "running";
    public static final String DONE = "done";
    public static final String STOPPED = "stopped";
    public static final String INTERRUPTED = "interrupted";

    private UndoRows() {
    }

    public record NewRun(long realmId, long changeId, Long problemId, String requestedBy, String writerRealm,
            String writerClientId, String planDigest, String planJson, Instant startedAt, List<NewStep> steps) {

        public NewRun {
            steps = List.copyOf(steps);
        }
    }

    public record NewStep(int seq, String kind, String sentence, String itemSeqs, String status) {
    }

    public record Run(long id, long realmId, long changeId, Long problemId, String requestedBy, String writerRealm,
            String writerClientId, String planDigest, int stepCount, Instant startedAt, Instant finishedAt,
            String outcome, Long resultCheckRunId, Long resultSnapshotId, Long resultChangeId, String resultHash,
            String checkMessage, String errorMessage, int written, int failed, int unknown, int notRun) {

        public boolean running() {
            return RUNNING.equals(outcome);
        }

        public boolean done() {
            return DONE.equals(outcome);
        }
    }

    public record Step(int seq, String kind, String sentence, String itemSeqs, String status, Integer httpStatus,
            String detail, Instant finishedAt) {
    }

    public record RunPage(List<Run> runs, int total) {
    }

    public record CanaryAfter(long id, String outcome) {
    }

    public record Item(long id, int seq, String category, String operation, String path) {
    }

    public record LaterChange(long id, Instant detectedAt, List<String> paths) {

        public LaterChange {
            paths = List.copyOf(paths);
        }
    }
}
