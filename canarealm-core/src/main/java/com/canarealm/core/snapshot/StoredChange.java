// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.time.Instant;

public record StoredChange(
        long realmId,
        long checkRunId,
        Instant startedAt,
        long snapshotId,
        Long changeId,
        Instant capturedAt,
        StoredSnapshot previous,
        String previousContent,
        String content,
        ResourceIndex index) {

    public boolean firstSnapshot() {
        return previous == null;
    }
}
