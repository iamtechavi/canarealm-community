// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import com.canarealm.core.events.AttributedItem;
import java.net.URI;
import java.time.Instant;
import java.util.List;

public record AlertContext(String realm, URI serverUrl, long changeId, long snapshotId, long previousSnapshotId,
        Instant detectedAt, List<AttributedItem> items) {

    public AlertContext {
        items = List.copyOf(items);
    }
}
