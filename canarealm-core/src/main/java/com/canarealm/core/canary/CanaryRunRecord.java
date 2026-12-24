// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import com.canarealm.core.analysis.NewProblem;
import com.canarealm.core.analysis.ResolvedProblem;
import java.time.Instant;
import java.util.List;

public record CanaryRunRecord(long realmId, String clientId, Instant startedAt, Instant finishedAt, CanaryTrigger trigger,
        CanaryOutcome outcome, CanaryError error, String errorMessage, Long tokenLifetimeSeconds, Long likelyChangeId,
        List<FailedExpectation> failures, List<ResolvedProblem> resolved, List<NewProblem> opened) {

    public CanaryRunRecord {
        failures = List.copyOf(failures);
        resolved = List.copyOf(resolved);
        opened = List.copyOf(opened);
        if ((outcome == CanaryOutcome.ERROR) != (error != null)) {
            throw new IllegalArgumentException("an error kind is needed exactly for runs that ended in an error");
        }
    }
}
