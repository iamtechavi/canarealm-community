// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.rules.Finding;
import java.util.List;

public record NewProblem(Finding finding, List<Integer> itemSeqs, List<QueuedNotification> notifications,
        List<Long> replaces) {

    public NewProblem {
        itemSeqs = List.copyOf(itemSeqs);
        notifications = List.copyOf(notifications);
        replaces = List.copyOf(replaces);
    }

    public NewProblem(Finding finding, List<Integer> itemSeqs, List<QueuedNotification> notifications) {
        this(finding, itemSeqs, notifications, List.of());
    }
}
