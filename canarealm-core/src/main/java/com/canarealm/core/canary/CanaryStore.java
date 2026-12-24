// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import com.canarealm.core.problem.OpenProblem;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CanaryStore {

    long realmId(URI serverUrl, String realm, Instant now);

    List<CanaryRunSummary> recentRuns(long realmId, String clientId, int limit);

    Optional<CanaryRunSummary> lastRun(long realmId, String clientId, CanaryOutcome outcome);

    Optional<CanaryRunSummary> firstRun(long realmId, String clientId);

    Optional<OpenProblem> openProblem(long realmId, String ruleId, String subjectKey);

    Optional<RecentChange> latestChange(long realmId, Instant after, Instant until);

    Optional<RecentChange> likelyCause(long realmId, Instant after, Instant until);

    int changeCount(long realmId, Instant after, Instant until);

    SavedCanaryRun save(CanaryRunRecord run);
}
