// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.storage.UndoRows.NewRun;
import com.canarealm.app.storage.UndoRows.NewStep;
import com.canarealm.app.storage.UndoRows.Run;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.SavedSnapshot;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class JdbcUndoStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-24T10:31:02Z");
    private static final CanonicalSnapshot PRISTINE = CanonicalSnapshot.of(CanonicalJson.parse("{\"format\":1,\"roles\":{}}"));
    private static final CanonicalSnapshot INCIDENT = CanonicalSnapshot.of(CanonicalJson.parse(
            "{\"format\":1,\"roles\":{\"SALES_MANAGER\":{}}}"));

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcUndoStore store = database.undoStore();
    private final long realm = database.store().realmId(URI.create("http://localhost:8180"), "shop", T0);
    private final long first = database.store().saveSnapshot(realm, T0, PRISTINE, null)
            .snapshotId();
    private final SavedSnapshot incident = database.store().saveSnapshot(realm, T0.plusSeconds(10),
            INCIDENT, first);

    @AfterEach
    void close() {
        database.close();
    }

    private NewRun run(String digest) {
        return new NewRun(realm, incident.changeId(), null, "admin (administrator password)", "master", "canarealm-writer",
                digest, "{\"steps\":[]}", T0.plusSeconds(60), List.of(
                        new NewStep(1, "scope-mapping-remove", "Remove role SALES_MANAGER", "1", "planned"),
                        new NewStep(2, "delete-realm-role", "Delete realm role SALES_MANAGER", "2", "planned")));
    }

    @Test
    void onlyOneUndoRunsPerRealmAtATimeAndTheRecordKeepsEveryStep() {
        Optional<Long> started = store.start(run("a".repeat(64)));
        assertThat(started).isPresent();
        assertThat(store.start(run("b".repeat(64)))).isEmpty();
        assertThat(store.runningRun(realm)).hasValueSatisfying(running -> assertThat(running.id()).isEqualTo(started.get()));

        long id = started.get();
        store.step(id, 1, "done", 204, null, T0.plusSeconds(61));
        store.step(id, 2, "failed", 403, "Keycloak refused it\n(403 Forbidden)", T0.plusSeconds(62));
        store.finish(id, UndoRows.STOPPED, T0.plusSeconds(63), null, null, null, null, null, "stopped");

        Run finished = store.run(realm, id).orElseThrow();
        assertThat(finished.outcome()).isEqualTo("stopped");
        assertThat(finished.written()).isEqualTo(1);
        assertThat(finished.failed()).isEqualTo(1);
        assertThat(finished.unknown()).isZero();
        assertThat(finished.notRun()).isZero();
        assertThat(store.planJson(realm, id)).contains("{\"steps\":[]}");
        assertThat(store.planJson(realm + 1, id)).isEmpty();
        assertThat(store.steps(id)).extracting(UndoRows.Step::detail).containsExactly(null,
                "Keycloak refused it (403 Forbidden)");
        assertThat(store.runningRun(realm)).isEmpty();
        assertThat(store.start(run("c".repeat(64)))).isPresent();
        assertThat(store.runs(realm, 0, 25).total()).isEqualTo(2);
        assertThat(store.runsForChange(realm, incident.changeId())).hasSize(2);
        assertThat(store.run(realm + 1, id)).isEmpty();
    }

    @Test
    void aFinishedRecordCannotBeFinishedAgainAndRunningOnesAreInterruptedAtStartup() {
        long id = store.start(run("a".repeat(64))).orElseThrow();
        assertThat(store.interruptRunning(T0.plusSeconds(90))).isOne();
        store.finish(id, UndoRows.DONE, T0.plusSeconds(91), null, null, null, null, null, null);

        assertThat(store.run(realm, id).orElseThrow().outcome()).isEqualTo("interrupted");
        assertThat(store.interruptRunning(T0.plusSeconds(92))).isZero();
    }

    @Test
    void theChangeMadeByAnUndoIsLinkedToIt() {
        long id = store.start(run("a".repeat(64))).orElseThrow();
        SavedSnapshot back = database.store().saveSnapshot(realm, T0.plusSeconds(70),
                PRISTINE, incident.snapshotId());
        store.finish(id, UndoRows.DONE, T0.plusSeconds(71), null, back.snapshotId(), back.changeId(),
                PRISTINE.hash(), null, null);

        assertThat(store.madeChange(realm, back.changeId())).hasValueSatisfying(run -> {
            assertThat(run.id()).isEqualTo(id);
            assertThat(run.resultHash()).isEqualTo(PRISTINE.hash());
        });
        assertThat(store.madeChange(realm, incident.changeId())).isEmpty();
        assertThat(store.laterChanges(realm, incident.changeId())).singleElement()
                .satisfies(later -> assertThat(later.id()).isEqualTo(back.changeId()));
    }

    @Test
    void anUnknownStepIsCountedApartFromAFailedOne() {
        long id = store.start(run("a".repeat(64))).orElseThrow();
        store.step(id, 1, "unknown", null, "Keycloak did not answer in time.", T0.plusSeconds(61));
        store.step(id, 2, "not-run", null, null, null);
        store.finish(id, UndoRows.STOPPED, T0.plusSeconds(63), null, null, null, null, null, null);

        Run stopped = store.run(realm, id).orElseThrow();
        assertThat(stopped.written()).isZero();
        assertThat(stopped.failed()).isZero();
        assertThat(stopped.unknown()).isOne();
        assertThat(stopped.notRun()).isOne();
    }

    @Test
    void theCanaryRunsAfterAChangeThatStartedDuringTheUndoAreFound() {
        for (int[] run : new int[][] {{30, 0}, {65, 0}, {66, 1}, {200, 0}}) {
            database.jdbc().sql("""
                            INSERT INTO canary_run (realm_id, client_id, started_at, finished_at, trigger_kind, outcome)
                            VALUES (:realm, 'canarealm-canary', :at, :at, :trigger, 'passed')""")
                    .param("realm", realm)
                    .param("at", Timestamps.of(T0.plusSeconds(run[0])))
                    .param("trigger", run[1] == 1 ? "scheduled" : "after-change")
                    .update();
        }

        assertThat(store.canaryRunsDuring(realm, T0.plusSeconds(60), T0.plusSeconds(70)))
                .singleElement().satisfies(run -> assertThat(run.outcome()).isEqualTo("passed"));
        assertThat(store.canaryRunsDuring(realm + 1, T0, T0.plusSeconds(300))).isEmpty();
    }

    @Test
    void theDatabaseRefusesARunningRecordWithoutItsMarker() {
        long id = store.start(run("a".repeat(64))).orElseThrow();
        assertThatThrownBy(() -> database.jdbc()
                        .sql("UPDATE undo_run SET running_marker = NULL WHERE id = :id").param("id", id).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
