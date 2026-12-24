// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.problem.OpenProblem;
import java.util.List;
import java.util.Locale;

public record ResolvedProblem(OpenProblem problem, Kind kind, String reason,
        List<QueuedNotification> notifications) {

    public enum Kind {
        FIXED,
        REPLACED,
        ACCEPTED;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public ResolvedProblem {
        notifications = List.copyOf(notifications);
    }
}
