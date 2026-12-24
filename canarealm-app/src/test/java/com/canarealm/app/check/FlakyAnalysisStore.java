// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.analysis.AnalysisStore;
import com.canarealm.core.analysis.ChangeAnalysis;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.StoredChange;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataAccessResourceFailureException;

final class FlakyAnalysisStore implements AnalysisStore {

    private final AnalysisStore delegate;
    private boolean failNextSave;

    FlakyAnalysisStore(AnalysisStore delegate) {
        this.delegate = delegate;
    }

    void failNextSave() {
        failNextSave = true;
    }

    @Override
    public Optional<Instant> lastSuccessfulCheckStart(long realmId, long beforeCheckRunId) {
        return delegate.lastSuccessfulCheckStart(realmId, beforeCheckRunId);
    }

    @Override
    public ResourceIndex resourceIndex(long snapshotId) {
        return delegate.resourceIndex(snapshotId);
    }

    @Override
    public void saveResourceIndex(long snapshotId, ResourceIndex index) {
        delegate.saveResourceIndex(snapshotId, index);
    }

    @Override
    public List<OpenProblem> openProblems(long realmId) {
        return delegate.openProblems(realmId);
    }

    @Override
    public void save(ChangeAnalysis analysis) {
        if (failNextSave) {
            failNextSave = false;
            throw new DataAccessResourceFailureException("connection is not available, request timed out after 5000ms");
        }
        delegate.save(analysis);
    }

    @Override
    public int analysisFailed(long changeId, Instant failedAt, String error) {
        return delegate.analysisFailed(changeId, failedAt, error);
    }

    @Override
    public List<Long> pendingChanges(long realmId, int maxAttempts) {
        return delegate.pendingChanges(realmId, maxAttempts);
    }

    @Override
    public Optional<StoredChange> storedChange(long changeId) {
        return delegate.storedChange(changeId);
    }

    @Override
    public List<Long> acceptProblems(long realmId, Collection<Long> problemIds, Instant acceptedAt) {
        return delegate.acceptProblems(realmId, problemIds, acceptedAt);
    }
}
