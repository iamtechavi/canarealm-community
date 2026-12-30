// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import com.canarealm.core.rules.Severity;
import java.time.Instant;

public record ClosedProblem(long problemId, String realm, String title, Severity severity, String ruleId,
        String subjectKey, String resolution, String reason, Instant closedAt) {
}
