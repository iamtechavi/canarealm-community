// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class InMemorySnapshotStore implements SnapshotStore {

    record Snapshot(long id, long realmId, Instant capturedAt, String hash, String content) {
    }

    record Change(long id, long realmId, long previousSnapshotId, long newSnapshotId, Instant detectedAt) {
    }

    record CheckRun(long id, long realmId, Instant startedAt, Instant finishedAt, CheckOutcome outcome, Long snapshotId,
            String errorMessage) {
    }

    private final Map<String, Long> realms = new LinkedHashMap<>();
    private final List<Snapshot> snapshots = new ArrayList<>();
    private final List<Change> changes = new ArrayList<>();
    private final Map<Long, CheckRun> checkRuns = new LinkedHashMap<>();
    private final Map<String, RuntimeException> failures = new HashMap<>();

    void failWith(RuntimeException failure) {
        failIn("realmId", failure);
    }

    void failIn(String method, RuntimeException failure) {
        failures.put(method, failure);
    }

    List<Snapshot> snapshots() {
        return snapshots;
    }

    List<Change> changes() {
        return changes;
    }

    List<CheckRun> checkRuns() {
        return List.copyOf(checkRuns.values());
    }

    @Override
    public synchronized long realmId(URI serverUrl, String realm, Instant now) {
        failIfAsked("realmId");
        return realms.computeIfAbsent(serverUrl + " " + realm, ignored -> (long) realms.size() + 1);
    }

    @Override
    public synchronized Optional<StoredSnapshot> latestSnapshot(long realmId) {
        return snapshots.reversed().stream()
                .filter(snapshot -> snapshot.realmId() == realmId)
                .findFirst()
                .map(snapshot -> new StoredSnapshot(snapshot.id(), realmId, snapshot.capturedAt(), snapshot.hash()));
    }

    @Override
    public synchronized SavedSnapshot saveSnapshot(long realmId, Instant capturedAt, CanonicalSnapshot snapshot,
            Long previousSnapshotId) {
        failIfAsked("saveSnapshot");
        long id = snapshots.size() + 1;
        snapshots.add(new Snapshot(id, realmId, capturedAt, snapshot.hash(), snapshot.json()));
        if (previousSnapshotId == null) {
            return new SavedSnapshot(id, null);
        }
        long changeId = changes.size() + 1;
        changes.add(new Change(changeId, realmId, previousSnapshotId, id, capturedAt));
        return new SavedSnapshot(id, changeId);
    }

    @Override
    public synchronized Optional<String> snapshotContent(long snapshotId) {
        return snapshots.stream().filter(snapshot -> snapshot.id() == snapshotId).map(Snapshot::content).findFirst();
    }

    @Override
    public synchronized long startCheckRun(long realmId, Instant startedAt) {
        long id = checkRuns.size() + 1;
        checkRuns.put(id, new CheckRun(id, realmId, startedAt, null, null, null, null));
        return id;
    }

    @Override
    public synchronized void finishCheckRun(long checkRunId, Instant finishedAt, CheckOutcome outcome, Long snapshotId,
            String errorMessage) {
        failIfAsked("finishCheckRun");
        CheckRun run = checkRuns.get(checkRunId);
        checkRuns.put(checkRunId, new CheckRun(checkRunId, run.realmId(), run.startedAt(), finishedAt, outcome,
                snapshotId, errorMessage));
    }

    private void failIfAsked(String method) {
        RuntimeException failure = failures.get(method);
        if (failure != null) {
            throw failure;
        }
    }
}
