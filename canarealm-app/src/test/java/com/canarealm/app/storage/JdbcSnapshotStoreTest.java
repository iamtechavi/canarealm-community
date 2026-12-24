// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.SavedSnapshot;
import com.canarealm.core.snapshot.StoredSnapshot;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class JdbcSnapshotStoreTest {

    private static final URI SERVER = URI.create("http://localhost:8180");
    private static final Instant T0 = Instant.parse("2026-12-20T10:00:00.123456Z");

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcSnapshotStore store = database.store();

    @AfterEach
    void close() {
        database.close();
    }

    private static CanonicalSnapshot snapshot(String json) {
        return CanonicalSnapshot.of(CanonicalJson.parse(json));
    }

    @Test
    void aRealmIsCreatedOnceAndFoundAgain() {
        long id = store.realmId(SERVER, "shop", T0);

        assertThat(store.realmId(SERVER, "shop", T0.plusSeconds(60))).isEqualTo(id);
        assertThat(store.realmId(SERVER, "other", T0)).isNotEqualTo(id);
        assertThat(store.realmId(URI.create("https://sso.example.com"), "shop", T0)).isNotEqualTo(id);
        assertThat(database.count("realm")).isEqualTo(3);
    }

    @Test
    void theFirstSnapshotHasNoChangeAndTheNextOneHas() {
        long realm = store.realmId(SERVER, "shop", T0);
        CanonicalSnapshot first = snapshot("{\"roles\":{}}");
        CanonicalSnapshot second = snapshot("{\"roles\":{\"SALES_MANAGER\":{}}}");

        SavedSnapshot saved1 = store.saveSnapshot(realm, T0, first, null);
        SavedSnapshot saved2 = store.saveSnapshot(realm, T0.plusSeconds(300), second, saved1.snapshotId());

        assertThat(saved1.changeId()).isNull();
        assertThat(saved2.changeId()).isNotNull();
        assertThat(database.count("snapshot")).isEqualTo(2);
        Map<String, Object> change = database.jdbc().sql("SELECT * FROM change").query().singleRow();
        assertThat(change).containsEntry("previous_snapshot_id", saved1.snapshotId())
                .containsEntry("new_snapshot_id", saved2.snapshotId())
                .containsEntry("realm_id", realm);
        assertThat(store.latestSnapshot(realm)).contains(
                new StoredSnapshot(saved2.snapshotId(), realm, T0.plusSeconds(300), second.hash()));
        assertThat(store.snapshotContent(saved1.snapshotId())).contains(first.json());
    }

    @Test
    void thereIsNoLatestSnapshotBeforeTheFirstCapture() {
        assertThat(store.latestSnapshot(store.realmId(SERVER, "shop", T0))).isEmpty();
        assertThat(store.snapshotContent(42)).isEmpty();
    }

    @Test
    void latestSnapshotIsPerRealm() {
        long shop = store.realmId(SERVER, "shop", T0);
        long other = store.realmId(SERVER, "other", T0);
        SavedSnapshot shopSnapshot = store.saveSnapshot(shop, T0, snapshot("{\"a\":1}"), null);
        store.saveSnapshot(other, T0.plusSeconds(1), snapshot("{\"b\":1}"), null);

        assertThat(store.latestSnapshot(shop)).map(StoredSnapshot::id).contains(shopSnapshot.snapshotId());
    }

    @Test
    void aCheckRunIsStartedAndFinished() {
        long realm = store.realmId(SERVER, "shop", T0);
        SavedSnapshot saved = store.saveSnapshot(realm, T0, snapshot("{}"), null);
        long run = store.startCheckRun(realm, T0);

        Map<String, Object> running = database.jdbc().sql("SELECT * FROM check_run WHERE id = :id").param("id", run)
                .query().singleRow();
        assertThat(running.get("finished_at")).isNull();
        assertThat(running.get("outcome")).isNull();

        store.finishCheckRun(run, T0.plusMillis(1500), CheckOutcome.UNCHANGED, saved.snapshotId(), null);

        Map<String, Object> finished = database.jdbc().sql("SELECT * FROM check_run WHERE id = :id").param("id", run)
                .query().singleRow();
        assertThat(finished).containsEntry("outcome", "unchanged").containsEntry("snapshot_id", saved.snapshotId());
        assertThat(finished.get("error_message")).isNull();
        OffsetDateTime finishedAt = database.jdbc().sql("SELECT finished_at FROM check_run WHERE id = :id")
                .param("id", run).query(OffsetDateTime.class).single();
        assertThat(finishedAt.toInstant()).isEqualTo(T0.plusMillis(1500));
    }

    @Test
    void aFailedCheckRunKeepsItsMessage() {
        long realm = store.realmId(SERVER, "shop", T0);
        long run = store.startCheckRun(realm, T0);

        store.finishCheckRun(run, T0, CheckOutcome.FAILED, null, "Keycloak is not reachable");

        assertThat(database.jdbc().sql("SELECT outcome, error_message FROM check_run").query().singleRow())
                .containsEntry("outcome", "failed")
                .containsEntry("error_message", "Keycloak is not reachable");
    }

    @Test
    void finishingAnUnknownCheckRunFails() {
        assertThatThrownBy(() -> store.finishCheckRun(99, T0, CheckOutcome.FAILED, null, "x"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theSchemaRejectsUnknownOutcomesAndDanglingReferences() {
        long realm = store.realmId(SERVER, "shop", T0);

        assertThatThrownBy(() -> database.jdbc()
                .sql("INSERT INTO check_run (realm_id, started_at, outcome) VALUES (:realm, :at, 'skipped')")
                .param("realm", realm).param("at", OffsetDateTime.ofInstant(T0, ZoneOffset.UTC)).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> store.saveSnapshot(realm, T0, snapshot("{}"), 12345L))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aSnapshotAndItsChangeAreSavedTogetherOrNotAtAll() {
        long realm = store.realmId(SERVER, "shop", T0);

        assertThatThrownBy(() -> store.saveSnapshot(realm, T0, snapshot("{}"), 12345L))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(database.count("snapshot")).isZero();
        assertThat(database.count("change")).isZero();
    }

    @Test
    void storesLargeSnapshots() {
        long realm = store.realmId(SERVER, "shop", T0);
        CanonicalSnapshot large = snapshot("{\"x\":\"" + "a".repeat(2_000_000) + "\"}");

        SavedSnapshot saved = store.saveSnapshot(realm, T0, large, null);

        assertThat(store.snapshotContent(saved.snapshotId())).contains(large.json());
    }
}
