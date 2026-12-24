// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.Json.object;
import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class SnapshotRecorderTest {

    private static final String READER_SECRET = "reader-secret-for-tests";
    private static final String CANARY_SECRET = "canary-secret-for-tests";
    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", READER_SECRET),
            new ClientCredentials("canarealm-canary", CANARY_SECRET),
            Duration.ofMinutes(5));

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-20T10:00:00.123456789Z"), ZoneOffset.UTC);

    private final InMemorySnapshotStore store = new InMemorySnapshotStore();
    private final MutableSource source = new MutableSource();
    private final SnapshotRecorder recorder = new SnapshotRecorder(TARGET, source,
            new RealmNormalizer(new SecretMasker(List.of(READER_SECRET, CANARY_SECRET))), store, CLOCK);

    private static ObjectNode realm(String... scopeRoles) {
        ObjectNode document = object("""
                {'realm': {'id': 'r', 'realm': 'shop', 'accessTokenLifespan': 300},
                 'clients': [{'id': 'c1', 'clientId': 'shop-web', 'redirectUris': ['http://b', 'http://a']},
                             {'id': 'c2', 'clientId': 'shop-api', 'secret': '**********'}],
                 'clientScopes': [{'id': 's1', 'name': 'roles', 'scopeMappings': {}}],
                 'defaultClientScopes': [], 'optionalClientScopes': [], 'roles': [], 'notVisible': ['groups']}
                """);
        ObjectNode mappings = (ObjectNode) document.at("/clientScopes/0/scopeMappings");
        for (String role : scopeRoles) {
            mappings.withArray("realmMappings").add(object("{'id': 'x-" + role + "', 'name': '" + role + "'}"));
        }
        return document;
    }

    private CheckResult check() {
        Optional<CheckResult> result = recorder.check();
        assertThat(result).isPresent();
        return result.get();
    }

    @Test
    void theFirstCaptureStoresTheFirstSnapshotWithoutAChange() {
        source.set(realm());

        CheckResult result = check();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(result.firstSnapshot()).isTrue();
        assertThat(result.snapshotId()).isEqualTo(1L);
        assertThat(result.changeId()).isNull();
        assertThat(result.startedAt()).isEqualTo(Instant.parse("2026-12-20T10:00:00.123456Z"));
        assertThat(store.snapshots()).hasSize(1);
        assertThat(store.changes()).isEmpty();
        assertThat(store.checkRuns()).singleElement().satisfies(run -> {
            assertThat(run.outcome()).isEqualTo(CheckOutcome.CHANGED);
            assertThat(run.snapshotId()).isEqualTo(1L);
            assertThat(run.finishedAt()).isNotNull();
            assertThat(run.errorMessage()).isNull();
        });
    }

    @Test
    void aSnapshotIsSavedOnlyWhenSomethingReallyChanges() {
        source.set(realm());
        check();
        ObjectNode reordered = realm();
        reordered.withArray("clients").insert(0, reordered.withArray("clients").remove(1));

        source.set(reordered);
        CheckResult unchanged = check();

        assertThat(unchanged.outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(unchanged.snapshotId()).isEqualTo(1L);
        assertThat(store.snapshots()).hasSize(1);

        source.set(realm("SALES_MANAGER"));
        CheckResult changed = check();

        assertThat(changed.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(changed.firstSnapshot()).isFalse();
        assertThat(changed.previousSnapshotId()).isEqualTo(1L);
        assertThat(changed.snapshotId()).isEqualTo(2L);
        assertThat(changed.changeId()).isEqualTo(1L);
        assertThat(store.snapshots()).hasSize(2);
        assertThat(store.changes()).singleElement().satisfies(change -> {
            assertThat(change.previousSnapshotId()).isEqualTo(1L);
            assertThat(change.newSnapshotId()).isEqualTo(2L);
        });

        source.set(realm());
        CheckResult reverted = check();

        assertThat(reverted.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(reverted.hash()).isEqualTo(store.snapshots().getFirst().hash());
        assertThat(store.snapshots()).hasSize(3);
        assertThat(store.changes()).hasSize(2);
        assertThat(store.checkRuns()).extracting(InMemorySnapshotStore.CheckRun::outcome).containsExactly(
                CheckOutcome.CHANGED, CheckOutcome.UNCHANGED, CheckOutcome.CHANGED, CheckOutcome.CHANGED);
    }

    @Test
    void aFailedReadIsRecordedWithoutASnapshotAndWithoutSecrets() {
        source.fail(new KeycloakApiException("token request failed: client_secret=" + READER_SECRET + " was rejected"));

        CheckResult result = check();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(result.errorMessage()).contains("token request failed").doesNotContain(READER_SECRET);
        assertThat(store.snapshots()).isEmpty();
        assertThat(store.checkRuns()).singleElement().satisfies(run -> {
            assertThat(run.outcome()).isEqualTo(CheckOutcome.FAILED);
            assertThat(run.snapshotId()).isNull();
            assertThat(run.errorMessage()).isEqualTo(result.errorMessage());
        });
    }

    @Test
    void aFailureWithoutAMessageIsNamedByItsType() {
        source.fail(new IllegalStateException());

        assertThat(check().errorMessage()).isEqualTo("IllegalStateException");
    }

    @Test
    void longErrorMessagesAreShortened() {
        source.fail(new KeycloakApiException("x".repeat(10_000)));

        assertThat(check().errorMessage()).hasSize(SecretRedactor.MAX_LENGTH);
    }

    @Test
    void aBrokenStoreNeverThrows() {
        source.set(realm());
        store.failWith(new IllegalStateException("database is down"));

        CheckResult result = check();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(result.checkRunId()).isNull();
        assertThat(result.errorMessage()).isEqualTo("the check could not be recorded: database is down");
    }

    @Test
    void aFailedSaveIsRecordedAsAFailedCheckWithoutAChange() {
        source.set(realm());
        check();
        source.set(realm("SALES_MANAGER"));
        store.failIn("saveSnapshot", new IllegalStateException("disk full"));

        CheckResult result = check();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(result.checkRunId()).isEqualTo(2L);
        assertThat(result.errorMessage()).isEqualTo("disk full");
        assertThat(store.snapshots()).hasSize(1);
        assertThat(store.changes()).isEmpty();
        assertThat(store.checkRuns()).extracting(InMemorySnapshotStore.CheckRun::outcome)
                .containsExactly(CheckOutcome.CHANGED, CheckOutcome.FAILED);
        assertThat(store.checkRuns().get(1).errorMessage()).isEqualTo("disk full");
    }

    @Test
    void aCheckResultThatCannotBeRecordedNeverThrows() {
        source.set(realm());
        store.failIn("finishCheckRun", new IllegalStateException("connection lost"));

        CheckResult result = check();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(result.checkRunId()).isEqualTo(1L);
        assertThat(result.errorMessage()).isEqualTo("the check result could not be recorded: connection lost");
    }

    @Test
    void aSnapshotThatStillContainsAConfiguredSecretIsNotStored() {
        ObjectNode leaking = realm();
        leaking.withArray("clients").add(object("{'id': 'c3', 'clientId': '" + CANARY_SECRET + "'}"));
        source.set(leaking);
        SnapshotRecorder withoutValueMasking = new SnapshotRecorder(TARGET, source,
                new RealmNormalizer(SecretMasker.keyNamesOnly()), store, CLOCK);

        CheckResult result = withoutValueMasking.check().orElseThrow();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(result.errorMessage()).contains("still contains a configured client secret");
        assertThat(store.snapshots()).isEmpty();
    }

    @Test
    void storedContentHasNoConfiguredSecret() {
        ObjectNode document = realm();
        document.withArray("clients").add(object("{'id': 'c3', 'clientId': 'x', 'description': 'uses " + READER_SECRET + "'}"));
        source.set(document);

        check();

        assertThat(store.snapshots().getFirst().content()).doesNotContain(READER_SECRET, CANARY_SECRET);
    }

    @Test
    void checksDoNotOverlap() throws Exception {
        CountDownLatch collecting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        source.set(() -> {
            collecting.countDown();
            await(release);
            return realm();
        });

        CompletableFuture<Optional<CheckResult>> first = CompletableFuture.supplyAsync(recorder::check);
        assertThat(collecting.await(5, TimeUnit.SECONDS)).isTrue();
        Optional<CheckResult> second = recorder.check();
        release.countDown();

        assertThat(second).isEmpty();
        assertThat(first.get(5, TimeUnit.SECONDS)).hasValueSatisfying(
                result -> assertThat(result.outcome()).isEqualTo(CheckOutcome.CHANGED));
        assertThat(store.checkRuns()).hasSize(1);
    }

    @Test
    void exclusiveWorkHoldsBackOtherChecksButMayRunItsOwnCheck() throws Exception {
        source.set(realm());
        CountDownLatch working = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<Optional<CheckResult>> exclusive = CompletableFuture.supplyAsync(() -> recorder
                .exclusive(Duration.ofSeconds(5), () -> {
                    working.countDown();
                    await(release);
                    return recorder.check().orElseThrow();
                }));
        assertThat(working.await(5, TimeUnit.SECONDS)).isTrue();
        Optional<CheckResult> other = recorder.check();
        Optional<String> waited = recorder.exclusive(Duration.ofMillis(50), () -> "never");
        release.countDown();

        assertThat(other).isEmpty();
        assertThat(waited).isEmpty();
        assertThat(exclusive.get(5, TimeUnit.SECONDS)).hasValueSatisfying(
                result -> assertThat(result.outcome()).isEqualTo(CheckOutcome.CHANGED));
        assertThat(store.checkRuns()).hasSize(1);
        assertThat(recorder.check()).isPresent();
    }

    @Test
    void theListenerGetsEveryStoredSnapshotWithThePreviousContentAndTheIndex() {
        List<StoredChange> received = new ArrayList<>();
        SnapshotRecorder listening = new SnapshotRecorder(TARGET, source,
                new RealmNormalizer(new SecretMasker(List.of(READER_SECRET, CANARY_SECRET))), store, CLOCK, change -> {
                    received.add(change);
                    return change.firstSnapshot() ? null : "2 change items";
                });
        source.set(realm());
        CheckResult first = listening.check().orElseThrow();
        listening.check().orElseThrow();
        source.set(realm("SALES_MANAGER"));
        CheckResult changed = listening.check().orElseThrow();

        assertThat(first.analysis()).isNull();
        assertThat(changed.analysis()).isEqualTo("2 change items");
        assertThat(received).hasSize(2);
        StoredChange baseline = received.get(0);
        assertThat(baseline.firstSnapshot()).isTrue();
        assertThat(baseline.changeId()).isNull();
        assertThat(baseline.previousContent()).isNull();
        assertThat(baseline.index().path("c1")).contains(List.of("clients", "shop-web"));
        StoredChange change = received.get(1);
        assertThat(change.firstSnapshot()).isFalse();
        assertThat(change.checkRunId()).isEqualTo(3L);
        assertThat(change.snapshotId()).isEqualTo(2L);
        assertThat(change.changeId()).isEqualTo(1L);
        assertThat(change.previous().id()).isEqualTo(1L);
        assertThat(change.previousContent()).isEqualTo(store.snapshots().get(0).content());
        assertThat(change.content()).isEqualTo(store.snapshots().get(1).content());
        assertThat(change.index().realmId()).contains("r");
        assertThat(change.index().toString()).doesNotContain(READER_SECRET);
    }

    @Test
    void aFailingListenerNeverBreaksTheCheck() {
        SnapshotRecorder listening = new SnapshotRecorder(TARGET, source,
                new RealmNormalizer(new SecretMasker(List.of(READER_SECRET, CANARY_SECRET))), store, CLOCK, change -> {
                    throw new IllegalStateException("rules exploded near " + READER_SECRET);
                });
        source.set(realm());

        CheckResult result = listening.check().orElseThrow();

        assertThat(result.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(result.analysis()).startsWith("analysis failed: rules exploded near").doesNotContain(READER_SECRET);
        assertThat(store.snapshots()).hasSize(1);
        assertThat(store.checkRuns()).singleElement().extracting(InMemorySnapshotStore.CheckRun::outcome)
                .isEqualTo(CheckOutcome.CHANGED);
    }

    @Test
    void pendingAnalysesRunAtTheStartOfEveryCheckAndAreReported() {
        List<String> calls = new ArrayList<>();
        ChangeListener listener = new ChangeListener() {
            @Override
            public String changeStored(StoredChange change) {
                calls.add("stored " + change.snapshotId());
                return change.firstSnapshot() ? null : "1 change item";
            }

            @Override
            public String pending(long realmId) {
                calls.add("pending " + realmId);
                return calls.size() == 1 ? null : "change 7 analysed again: 2 change items";
            }
        };
        SnapshotRecorder listening = new SnapshotRecorder(TARGET, source,
                new RealmNormalizer(new SecretMasker(List.of(READER_SECRET, CANARY_SECRET))), store, CLOCK, listener);
        source.set(realm());
        CheckResult first = listening.check().orElseThrow();
        CheckResult unchanged = listening.check().orElseThrow();
        source.set(realm("SALES_MANAGER"));
        CheckResult changed = listening.check().orElseThrow();

        assertThat(calls).containsExactly("pending 1", "stored 1", "pending 1", "pending 1", "stored 2");
        assertThat(first.analysis()).isNull();
        assertThat(unchanged.analysis()).isEqualTo("change 7 analysed again: 2 change items");
        assertThat(changed.analysis()).isEqualTo("change 7 analysed again: 2 change items; 1 change item");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static final class MutableSource implements SnapshotSource {

        private volatile Supplier<JsonNode> next = () -> {
            throw new IllegalStateException("no document");
        };

        void set(JsonNode document) {
            next = () -> document;
        }

        void set(Supplier<JsonNode> supplier) {
            next = supplier;
        }

        void fail(RuntimeException failure) {
            next = () -> {
                throw failure;
            };
        }

        @Override
        public JsonNode collect() {
            return next.get();
        }
    }
}
