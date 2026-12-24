// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.time.Instant;

public record StoredSnapshot(long id, long realmId, Instant capturedAt, String hash) {
}
