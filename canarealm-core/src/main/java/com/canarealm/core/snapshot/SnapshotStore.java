// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

public interface SnapshotStore {

    long realmId(URI serverUrl, String realm, Instant now);

    Optional<StoredSnapshot> latestSnapshot(long realmId);

    SavedSnapshot saveSnapshot(long realmId, Instant capturedAt, CanonicalSnapshot snapshot, Long previousSnapshotId);

    Optional<String> snapshotContent(long snapshotId);

    long startCheckRun(long realmId, Instant startedAt);

    void finishCheckRun(long checkRunId, Instant finishedAt, CheckOutcome outcome, Long snapshotId, String errorMessage);
}
