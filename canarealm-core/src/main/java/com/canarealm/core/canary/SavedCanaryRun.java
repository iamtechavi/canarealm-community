// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import java.util.List;

public record SavedCanaryRun(long runId, List<Long> openedProblemIds, int queuedNotifications) {

    public SavedCanaryRun {
        openedProblemIds = List.copyOf(openedProblemIds);
    }
}
