// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import com.canarealm.core.config.KeycloakTarget;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class SnapshotRecorder {

    private final KeycloakTarget target;
    private final SnapshotSource source;
    private final RealmNormalizer normalizer;
    private final SnapshotStore store;
    private final Clock clock;
    private final SecretRedactor redactor;
    private final SecretMasker masker;
    private final ChangeListener listener;
    private final ReentrantLock running = new ReentrantLock();

    public SnapshotRecorder(KeycloakTarget target, SnapshotSource source, RealmNormalizer normalizer,
            SnapshotStore store, Clock clock) {
        this(target, source, normalizer, store, clock, ChangeListener.NONE);
    }

    public SnapshotRecorder(KeycloakTarget target, SnapshotSource source, RealmNormalizer normalizer,
            SnapshotStore store, Clock clock, ChangeListener listener) {
        this.target = target;
        this.source = source;
        this.normalizer = normalizer;
        this.store = store;
        this.clock = clock;
        List<String> secrets = List.of(target.reader().clientSecret(), target.canary().clientSecret());
        this.redactor = new SecretRedactor(secrets);
        this.masker = new SecretMasker(secrets);
        this.listener = listener;
    }

    public Optional<CheckResult> check() {
        if (!running.tryLock()) {
            return Optional.empty();
        }
        try {
            return Optional.of(runCheck());
        } finally {
            running.unlock();
        }
    }

    public Optional<CheckResult> check(Duration waitForRunningCheck) {
        try {
            if (!running.tryLock(waitForRunningCheck.toMillis(), TimeUnit.MILLISECONDS)) {
                return Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        try {
            return Optional.of(runCheck());
        } finally {
            running.unlock();
        }
    }

    public <T> Optional<T> exclusive(Duration waitForRunningCheck, Supplier<T> work) {
        try {
            if (!running.tryLock(waitForRunningCheck.toMillis(), TimeUnit.MILLISECONDS)) {
                return Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        try {
            return Optional.of(work.get());
        } finally {
            running.unlock();
        }
    }

    private CheckResult runCheck() {
        Instant startedAt = now();
        long realmId;
        long checkRunId;
        try {
            realmId = store.realmId(target.url(), target.realm(), startedAt);
            checkRunId = store.startCheckRun(realmId, startedAt);
        } catch (RuntimeException e) {
            return CheckResult.failed(null, startedAt, now(), "the check could not be recorded: " + describe(e));
        }
        String earlier = pending(realmId);
        CheckResult result;
        try {
            result = capture(realmId, checkRunId, startedAt);
        } catch (RuntimeException e) {
            result = CheckResult.failed(checkRunId, startedAt, now(), describe(e));
        }
        result = result.withEarlierAnalysis(earlier);
        try {
            store.finishCheckRun(checkRunId, result.finishedAt(), result.outcome(), result.snapshotId(),
                    result.errorMessage());
        } catch (RuntimeException e) {
            return CheckResult.failed(checkRunId, startedAt, now(), "the check result could not be recorded: " + describe(e));
        }
        return result;
    }

    private CheckResult capture(long realmId, long checkRunId, Instant startedAt) {
        JsonNode raw = source.collect();
        ObjectNode canonical = normalizer.normalize(raw);
        if (masker.containsKnownSecret(canonical)) {
            throw new IllegalStateException("the canonical snapshot still contains a configured client secret; it was not stored");
        }
        CanonicalSnapshot snapshot = CanonicalSnapshot.of(canonical);
        Optional<StoredSnapshot> latest = store.latestSnapshot(realmId);
        Instant capturedAt = now();
        if (latest.isPresent() && latest.get().hash().equals(snapshot.hash())) {
            return CheckResult.unchanged(checkRunId, startedAt, capturedAt, latest.get());
        }
        Long previousId = latest.map(StoredSnapshot::id).orElse(null);
        SavedSnapshot saved = store.saveSnapshot(realmId, capturedAt, snapshot, previousId);
        String analysis = changeStored(new Saved(realmId, checkRunId, startedAt, capturedAt, saved, latest.orElse(null)),
                snapshot, raw);
        return CheckResult.changed(checkRunId, startedAt, now(), saved, previousId, snapshot.hash(), analysis);
    }

    private String pending(long realmId) {
        if (listener == ChangeListener.NONE) {
            return null;
        }
        try {
            return listener.pending(realmId);
        } catch (RuntimeException e) {
            return "analysis failed: the pending analyses could not be run: " + describe(e);
        }
    }

    private String changeStored(Saved saved, CanonicalSnapshot snapshot, JsonNode raw) {
        if (listener == ChangeListener.NONE) {
            return null;
        }
        try {
            StoredSnapshot previous = saved.previous();
            String previousContent = previous == null ? null : store.snapshotContent(previous.id())
                    .orElseThrow(() -> new IllegalStateException("snapshot " + previous.id() + " has no content"));
            return listener.changeStored(new StoredChange(saved.realmId(), saved.checkRunId(), saved.startedAt(),
                    saved.snapshot().snapshotId(), saved.snapshot().changeId(), saved.capturedAt(), previous,
                    previousContent, snapshot.json(), normalizer.index(raw)));
        } catch (RuntimeException e) {
            return "analysis failed: " + describe(e);
        }
    }

    private record Saved(long realmId, long checkRunId, Instant startedAt, Instant capturedAt, SavedSnapshot snapshot,
            StoredSnapshot previous) {
    }

    private String describe(RuntimeException e) {
        String message = e.getMessage();
        String text = message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
        return redactor.redact(text);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
