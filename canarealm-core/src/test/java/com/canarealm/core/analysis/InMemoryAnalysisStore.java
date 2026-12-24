// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.StoredChange;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

final class InMemoryAnalysisStore implements AnalysisStore {

    record Failure(long changeId, Instant at, String error) {
    }

    private final Map<Long, ResourceIndex> indexes = new HashMap<>();
    private final Map<Long, OpenProblem> open = new LinkedHashMap<>();
    private final List<ChangeAnalysis> saved = new ArrayList<>();
    private final List<Failure> failures = new ArrayList<>();
    private final Map<Long, StoredChange> changes = new TreeMap<>();
    private final Map<Long, Integer> attempts = new HashMap<>();
    private final Set<Long> analysed = new HashSet<>();
    private final List<Long> accepted = new ArrayList<>();
    private Instant lastCheckStart;
    private RuntimeException saveFailure;
    private int saveFailuresLeft;
    private long nextProblemId = 1;

    void lastCheckStart(Instant start) {
        lastCheckStart = start;
    }

    void failSaveWith(RuntimeException failure) {
        failSaveWith(failure, Integer.MAX_VALUE);
    }

    void failSaveWith(RuntimeException failure, int times) {
        saveFailure = failure;
        saveFailuresLeft = times;
    }

    void remember(StoredChange change) {
        changes.put(change.changeId(), change);
    }

    List<ChangeAnalysis> saved() {
        return saved;
    }

    List<Failure> failures() {
        return failures;
    }

    List<Long> accepted() {
        return accepted;
    }

    Map<Long, ResourceIndex> indexes() {
        return indexes;
    }

    @Override
    public Optional<Instant> lastSuccessfulCheckStart(long realmId, long beforeCheckRunId) {
        return Optional.ofNullable(lastCheckStart);
    }

    @Override
    public ResourceIndex resourceIndex(long snapshotId) {
        return indexes.getOrDefault(snapshotId, ResourceIndex.empty());
    }

    @Override
    public void saveResourceIndex(long snapshotId, ResourceIndex index) {
        indexes.put(snapshotId, index);
    }

    @Override
    public List<OpenProblem> openProblems(long realmId) {
        return List.copyOf(open.values());
    }

    @Override
    public void save(ChangeAnalysis analysis) {
        if (saveFailure != null && saveFailuresLeft > 0) {
            saveFailuresLeft--;
            throw saveFailure;
        }
        saved.add(analysis);
        analysed.add(analysis.changeId());
        analysis.moved().forEach(problem -> open.put(problem.id(), problem));
        analysis.resolved().forEach(resolved -> open.remove(resolved.problem().id()));
        for (NewProblem problem : analysis.opened()) {
            List<String> paths = new ArrayList<>();
            analysis.items().stream().filter(item -> problem.itemSeqs().contains(item.seq()))
                    .forEach(item -> paths.add(item.item().pointer()));
            long id = nextProblemId++;
            open.put(id, new OpenProblem(id, problem.finding().ruleId(), problem.finding().subjectKey(),
                    problem.finding().severity(), problem.finding().title(),
                    CanonicalJson.parse(CanonicalJson.write(problem.finding().resolveData())), analysis.changeId(),
                    analysis.snapshotId(), analysis.analyzedAt(), paths));
        }
    }

    @Override
    public int analysisFailed(long changeId, Instant failedAt, String error) {
        failures.add(new Failure(changeId, failedAt, error));
        return attempts.merge(changeId, 1, Integer::sum);
    }

    @Override
    public List<Long> pendingChanges(long realmId, int maxAttempts) {
        return changes.keySet().stream()
                .filter(id -> !analysed.contains(id) && attempts.getOrDefault(id, 0) < maxAttempts)
                .toList();
    }

    @Override
    public Optional<StoredChange> storedChange(long changeId) {
        return Optional.ofNullable(changes.get(changeId));
    }

    @Override
    public List<Long> acceptProblems(long realmId, Collection<Long> problemIds, Instant acceptedAt) {
        List<Long> closed = new ArrayList<>();
        for (Long id : problemIds) {
            if (open.remove(id) != null) {
                closed.add(id);
                accepted.add(id);
            }
        }
        return closed;
    }
}
