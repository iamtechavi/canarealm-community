// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.StoredChange;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AnalysisStore {

    Optional<Instant> lastSuccessfulCheckStart(long realmId, long beforeCheckRunId);

    ResourceIndex resourceIndex(long snapshotId);

    void saveResourceIndex(long snapshotId, ResourceIndex index);

    List<OpenProblem> openProblems(long realmId);

    void save(ChangeAnalysis analysis);

    int analysisFailed(long changeId, Instant failedAt, String error);

    List<Long> pendingChanges(long realmId, int maxAttempts);

    Optional<StoredChange> storedChange(long changeId);

    List<Long> acceptProblems(long realmId, Collection<Long> problemIds, Instant acceptedAt);
}
