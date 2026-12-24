// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import com.canarealm.core.rules.Severity;
import java.time.Instant;
import java.util.List;

public record RecentChange(long changeId, Instant detectedAt, List<String> sentences, List<String> whoLines,
        ChangeProblem problem) {

    public RecentChange {
        sentences = List.copyOf(sentences);
        whoLines = List.copyOf(whoLines);
    }

    public record ChangeProblem(long id, Severity severity, String title, String suggestedFix, boolean open) {
    }
}
