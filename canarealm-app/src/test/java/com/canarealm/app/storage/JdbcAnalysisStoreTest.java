// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.SavedSnapshot;
import java.net.URI;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class JdbcAnalysisStoreTest {

    private static final URI SERVER = URI.create("http://localhost:8180");
    private static final Instant T0 = Instant.parse("2026-12-21T10:00:00.123456Z");

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcAnalysisStore store = database.analysisStore();
    private final long realm = database.store().realmId(SERVER, "shop", T0);

    @AfterEach
    void close() {
        database.close();
    }

    private SavedSnapshot snapshot(String json, Long previous) {
        return database.store().saveSnapshot(realm, T0, CanonicalSnapshot.of(CanonicalJson.parse(json)), previous);
    }

    @Test
    void theResourceIndexIsStoredPerSnapshotAndReplacedWhenSavedAgain() {
        long snapshot = snapshot("{\"a\":1}", null).snapshotId();
        ResourceIndex index = new ResourceIndex(Map.of(
                "web-uuid", List.of("clients", "shop-web"),
                "m-uuid", List.of("clientScopes", "roles", "protocolMappers", "realm roles"),
                "odd-uuid", List.of("clients", "a/b~c")));

        store.saveResourceIndex(snapshot, index);
        store.saveResourceIndex(snapshot, index);

        assertThat(store.resourceIndex(snapshot)).isEqualTo(index);
        assertThat(database.count("snapshot_resource")).isEqualTo(3);
        assertThat(store.resourceIndex(snapshot + 1)).isEqualTo(ResourceIndex.empty());
        store.saveResourceIndex(snapshot, ResourceIndex.empty());
        assertThat(database.count("snapshot_resource")).isZero();
    }

    @Test
    void theLastSuccessfulCheckIgnoresFailedAndLaterRuns() {
        long first = database.store().startCheckRun(realm, T0);
        database.store().finishCheckRun(first, T0.plusSeconds(1), CheckOutcome.CHANGED, null, null);
        long second = database.store().startCheckRun(realm, T0.plusSeconds(60));
        database.store().finishCheckRun(second, T0.plusSeconds(61), CheckOutcome.UNCHANGED, null, null);
        long failed = database.store().startCheckRun(realm, T0.plusSeconds(120));
        database.store().finishCheckRun(failed, T0.plusSeconds(121), CheckOutcome.FAILED, null, "down");
        long current = database.store().startCheckRun(realm, T0.plusSeconds(180));

        assertThat(store.lastSuccessfulCheckStart(realm, current)).contains(T0.plusSeconds(60));
        assertThat(store.lastSuccessfulCheckStart(realm, second)).contains(T0);
        assertThat(store.lastSuccessfulCheckStart(realm, first)).isEmpty();
    }

    @Test
    void aFailedAnalysisIsRecordedOnTheChange() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        SavedSnapshot second = snapshot("{\"a\":2}", first.snapshotId());

        assertThat(store.pendingChanges(realm, 5)).containsExactly(second.changeId());
        assertThat(store.analysisFailed(second.changeId(), T0, "x".repeat(3000))).isEqualTo(1);
        assertThat(store.analysisFailed(second.changeId(), T0, "again")).isEqualTo(2);

        Map<String, Object> change = database.jdbc().sql("SELECT analyzed_at, analysis_error FROM change").query().singleRow();
        assertThat((String) change.get("analysis_error")).isEqualTo("again");
        assertThat(change.get("analyzed_at")).isNotNull();
        assertThat(store.pendingChanges(realm, 5)).containsExactly(second.changeId());
        assertThat(store.pendingChanges(realm, 2)).isEmpty();
    }

    @Test
    void aStoredChangeCanBeLoadedAgainWithItsCheckRunAndIndex() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        long run = database.store().startCheckRun(realm, T0.plusSeconds(5));
        SavedSnapshot second = database.store().saveSnapshot(realm, T0.plusSeconds(6),
                CanonicalSnapshot.of(CanonicalJson.parse("{\"a\":2}")), first.snapshotId());
        database.store().finishCheckRun(run, T0.plusSeconds(6), CheckOutcome.CHANGED, second.snapshotId(), null);
        ResourceIndex index = new ResourceIndex(Map.of("web-uuid", List.of("clients", "shop-web")));
        store.saveResourceIndex(second.snapshotId(), index);

        assertThat(store.storedChange(second.changeId())).hasValueSatisfying(change -> {
            assertThat(change.realmId()).isEqualTo(realm);
            assertThat(change.checkRunId()).isEqualTo(run);
            assertThat(change.startedAt()).isEqualTo(T0.plusSeconds(5));
            assertThat(change.snapshotId()).isEqualTo(second.snapshotId());
            assertThat(change.previous().id()).isEqualTo(first.snapshotId());
            assertThat(change.previousContent()).isEqualTo("{\"a\":1}");
            assertThat(change.content()).isEqualTo("{\"a\":2}");
            assertThat(change.capturedAt()).isEqualTo(T0.plusSeconds(6));
            assertThat(change.index()).isEqualTo(index);
        });
        assertThat(store.storedChange(999)).isEmpty();
    }

    @Test
    void acceptedProblemsAreClosedOnce() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        SavedSnapshot second = snapshot("{\"a\":2}", first.snapshotId());
        long problem = openProblem(second, "clientScope:roles|realmRole:X");

        assertThat(store.acceptProblems(realm, List.of(problem, 999L), T0)).containsExactly(problem);
        assertThat(store.acceptProblems(realm, List.of(problem), T0)).isEmpty();
        assertThat(store.openProblems(realm)).isEmpty();
        assertThat(database.jdbc().sql("SELECT resolution, resolved_reason, resolved_change_id FROM problem").query()
                .singleRow()).containsEntry("resolution", "accepted").containsEntry("resolved_change_id", null);
    }

    private long openProblem(SavedSnapshot snapshot, String subject) {
        database.jdbc().sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_at)
                        VALUES (:realm, 'scope-mapping', :subject, 'danger', 't', 'e', 'f', '{}', 'open', 1, :change,
                            :snapshot, CURRENT_TIMESTAMP)""")
                .param("realm", realm).param("subject", subject).param("change", snapshot.changeId())
                .param("snapshot", snapshot.snapshotId()).update();
        return database.jdbc().sql("SELECT MAX(id) FROM problem").query(Long.class).single();
    }

    @Test
    void onlyOneProblemPerRuleAndSubjectCanBeOpenButResolvedOnesDoNotCollide() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        SavedSnapshot second = snapshot("{\"a\":2}", first.snapshotId());
        String insert = """
                INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix, resolve_data,
                    state, open_marker, opened_change_id, opened_snapshot_id, opened_at, resolved_change_id, resolved_at,
                    resolution)
                VALUES (:realm, 'scope-mapping', 'clientScope:roles|realmRole:X', 'danger', 't', 'e', 'f', '{}', :state, :marker,
                    :change, :snapshot, CURRENT_TIMESTAMP, :resolvedChange, :resolvedAt,
                    CASE WHEN :state = 'resolved' THEN 'fixed' END)""";
        Object[][] rows = {
                {"resolved", null, second.changeId(), OffsetDateTime.now()},
                {"resolved", null, second.changeId(), OffsetDateTime.now()},
                {"open", 1, null, null}};
        for (Object[] row : rows) {
            database.jdbc().sql(insert).param("realm", realm).param("state", row[0]).param("marker", row[1], Types.SMALLINT)
                    .param("change", second.changeId()).param("snapshot", second.snapshotId())
                    .param("resolvedChange", row[2], Types.BIGINT)
                    .param("resolvedAt", row[3], Types.TIMESTAMP_WITH_TIMEZONE).update();
        }

        assertThatThrownBy(() -> database.jdbc().sql(insert).param("realm", realm).param("state", "open").param("marker", 1)
                .param("change", second.changeId()).param("snapshot", second.snapshotId())
                .param("resolvedChange", null, Types.BIGINT)
                .param("resolvedAt", null, Types.TIMESTAMP_WITH_TIMEZONE).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> database.jdbc().sql(insert).param("realm", realm).param("state", "open").param("marker", null,
                        Types.SMALLINT)
                .param("change", second.changeId()).param("snapshot", second.snapshotId())
                .param("resolvedChange", null, Types.BIGINT)
                .param("resolvedAt", null, Types.TIMESTAMP_WITH_TIMEZONE).update())
                .as("an open problem needs the open marker")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(store.openProblems(realm)).singleElement()
                .satisfies(problem -> assertThat(problem.subjectKey()).isEqualTo("clientScope:roles|realmRole:X"));
    }

    @Test
    void theSettingPathRecordsTheSettingAsTheOneWhoAccepted() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        long problem = openProblem(snapshot("{\"a\":2}", first.snapshotId()), "clientScope:roles|realmRole:Y");

        store.acceptProblems(realm, List.of(problem), T0);

        assertThat(database.jdbc().sql("SELECT accepted_by, accepted_at, accepted_reason FROM problem").query().singleRow())
                .containsEntry("accepted_by", "canarealm.problems.accepted").containsEntry("accepted_reason", null)
                .extractingByKey("accepted_at").isNotNull();
    }

    @Test
    void acceptingInTheWebInterfaceStoresWhoWhenAndWhyAndQueuesNothing() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        long problem = openProblem(snapshot("{\"a\":2}", first.snapshotId()), "clientScope:roles|realmRole:Z");

        assertThat(store.acceptProblem(realm, problem, "ops-admin (Keycloak sign-in)", "Intended, OPS-1", T0)).isTrue();
        assertThat(store.acceptProblem(realm, problem, "ops-admin (Keycloak sign-in)", "again", T0)).isFalse();
        assertThat(store.acceptProblem(realm + 1, problem, "x", "y", T0)).isFalse();

        assertThat(database.jdbc().sql("""
                        SELECT state, resolution, resolved_reason, accepted_by, accepted_reason, open_marker FROM problem""")
                .query().singleRow())
                .containsEntry("state", "resolved").containsEntry("resolution", "accepted")
                .containsEntry("resolved_reason", "it was accepted in Canarealm by ops-admin (Keycloak sign-in)")
                .containsEntry("accepted_by", "ops-admin (Keycloak sign-in)").containsEntry("accepted_reason", "Intended, OPS-1")
                .containsEntry("open_marker", null);
        assertThat(database.count("notification")).isZero();
        assertThat(store.openProblems(realm)).isEmpty();
    }

    @Test
    void anAcceptedProblemMustNameWhoAcceptedIt() {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        long problem = openProblem(snapshot("{\"a\":2}", first.snapshotId()), "clientScope:roles|realmRole:W");

        assertThatThrownBy(() -> database.jdbc().sql("""
                        UPDATE problem SET state = 'resolved', open_marker = NULL, resolution = 'accepted',
                            resolved_at = CURRENT_TIMESTAMP WHERE id = :id""").param("id", problem).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anAcceptThatCommitsFirstKeepsAConcurrentFixFromResolvingTheProblemAgain() throws Exception {
        SavedSnapshot first = snapshot("{\"a\":1}", null);
        SavedSnapshot second = snapshot("{\"a\":2}", first.snapshotId());
        SavedSnapshot third = snapshot("{\"a\":1}", second.snapshotId());
        long problem = openProblem(second, "clientScope:roles|realmRole:V");
        ProblemRows rows = new ProblemRows(database.jdbc());
        int[] fixed = {-1};
        Thread fix = Thread.ofPlatform().unstarted(() -> fixed[0] = database.transactions().execute(status ->
                rows.resolve(problem, "fixed", "the role is gone", third.changeId(), third.snapshotId(), null, T0)));

        database.transactions().executeWithoutResult(status -> {
            assertThat(rows.accept(problem, realm, "accepted", "admin (administrator password)", "intended", T0))
                    .isEqualTo(1);
            fix.start();
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        fix.join(10_000);

        assertThat(fixed[0]).isZero();
        assertThat(database.jdbc().sql("SELECT resolution, resolved_change_id FROM problem WHERE id = :id")
                .param("id", problem).query().singleRow()).containsEntry("resolution", "accepted")
                .containsEntry("resolved_change_id", null);
    }
}
