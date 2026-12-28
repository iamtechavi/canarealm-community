// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.web.UiFixtures;
import com.canarealm.core.alert.Alert;
import com.canarealm.core.alert.ChatSummary;
import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.analysis.NewProblem;
import com.canarealm.core.analysis.QueuedNotification;
import com.canarealm.core.analysis.ResolvedProblem;
import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryOutcome;
import com.canarealm.core.canary.CanaryRunRecord;
import com.canarealm.core.canary.CanaryTrigger;
import com.canarealm.core.canary.FailedExpectation;
import com.canarealm.core.canary.SavedCanaryRun;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SavedSnapshot;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotStore;
import com.canarealm.core.snapshot.StoredSnapshot;
import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "canarealm.scheduler.enabled=false")
@ActiveProfiles("local")
@DirtiesContext
class JdbcSnapshotStorePostgresIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final URI SERVER = URI.create("http://localhost:8180");
    private static final Instant T0 = Instant.parse("2026-12-20T10:00:00.123456Z");

    @Autowired
    private SnapshotStore store;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Flyway flyway;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcAnalysisStore analysisStore;

    @Autowired
    private JdbcNotificationOutbox outbox;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private JdbcUiQueries uiQueries;

    @Autowired
    private JdbcCanaryStore canaryStore;

    @Autowired
    private JdbcUndoStore undoStore;

    @Autowired
    private JdbcAppState appState;

    @Test
    void flywayCreatesTheSchemaOnPostgres() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
        }
        MigrationInfo current = flyway.info().current();
        assertThat(current.getVersion().getVersion()).isEqualTo("6");
        assertThat(flyway.info().applied()).hasSize(6);
        assertThat(current.getState().isApplied()).isTrue();
        assertThat(jdbc.sql("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'")
                .query(String.class).list())
                .contains("realm", "snapshot", "change", "check_run", "flyway_schema_history", "snapshot_resource",
                        "change_item", "change_event", "change_item_event", "problem", "problem_change_item", "notification",
                        "canary_run", "canary_failure", "undo_run", "undo_step", "app_state");
    }

    @Test
    void appStateRaisesTimesOnlyForwardOnPostgres() {
        Instant at = Instant.parse("2027-01-20T12:00:00Z");

        assertThat(appState.raiseTime("pg.time", at, at)).isTrue();
        assertThat(appState.raiseTime("pg.time", at.minusSeconds(60), at)).isFalse();
        assertThat(appState.raiseTime("pg.time", at.plusSeconds(60), at)).isTrue();
        appState.write("pg.text", "value", null, at);
        appState.write("pg.text", "newer", at, at.plusSeconds(1));

        assertThat(appState.read("pg.time").orElseThrow().time()).isEqualTo(at.plusSeconds(60));
        assertThat(appState.read("pg.text").orElseThrow().text()).isEqualTo("newer");
        assertThat(appState.read("pg.text").orElseThrow().updatedAt()).isEqualTo(at.plusSeconds(1));
    }

    @Test
    void onlyOneUndoRunsPerRealmOnPostgresToo() {
        long realm = store.realmId(SERVER, "pg-undo", T0);
        long first = store.saveSnapshot(realm, T0, CanonicalSnapshot.of(JsonNodeFactory.instance.objectNode()
                .put("format", 1)), null).snapshotId();
        Long change = store.saveSnapshot(realm, T0.plusSeconds(1), CanonicalSnapshot.of(JsonNodeFactory.instance
                .objectNode().put("format", 1).put("x", 1)), first).changeId();
        UndoRows.NewRun run = new UndoRows.NewRun(realm, change, null, "admin (administrator password)", "master",
                "canarealm-writer", "a".repeat(64), "{}", T0.plusSeconds(2),
                List.of(new UndoRows.NewStep(1, "realm-update", "Set realm setting 'x' back", "1", "planned")));

        Optional<Long> started = undoStore.start(run);
        assertThat(started).isPresent();
        assertThat(undoStore.start(run)).isEmpty();
        undoStore.step(started.get(), 1, "done", 204, null, T0.plusSeconds(3));
        undoStore.finish(started.get(), UndoRows.DONE, T0.plusSeconds(4), null, null, null, null, null, null);
        assertThat(undoStore.run(realm, started.get()).orElseThrow().written()).isOne();
        assertThat(undoStore.start(run)).isPresent();
    }

    @Test
    void storesSnapshotsChangesAndCheckRuns() {
        long realm = store.realmId(SERVER, "pg-shop", T0);
        assertThat(store.realmId(SERVER, "pg-shop", T0)).isEqualTo(realm);
        CanonicalSnapshot first = CanonicalSnapshot.of(CanonicalJson.parse("{\"roles\":{}}"));
        CanonicalSnapshot second = CanonicalSnapshot.of(CanonicalJson.parse("{\"roles\":{\"SALES_MANAGER\":{}}}"));
        long run = store.startCheckRun(realm, T0);

        SavedSnapshot saved1 = store.saveSnapshot(realm, T0, first, null);
        SavedSnapshot saved2 = store.saveSnapshot(realm, T0.plusSeconds(300), second, saved1.snapshotId());
        store.finishCheckRun(run, T0.plusSeconds(301), CheckOutcome.CHANGED, saved2.snapshotId(), null);

        assertThat(saved1.changeId()).isNull();
        assertThat(store.latestSnapshot(realm)).contains(
                new StoredSnapshot(saved2.snapshotId(), realm, T0.plusSeconds(300), second.hash()));
        assertThat(store.snapshotContent(saved1.snapshotId())).contains(first.json());
        Map<String, Object> change = jdbc.sql("SELECT * FROM change WHERE id = :id").param("id", saved2.changeId())
                .query().singleRow();
        assertThat(change).containsEntry("previous_snapshot_id", saved1.snapshotId())
                .containsEntry("new_snapshot_id", saved2.snapshotId());
        assertThat(jdbc.sql("SELECT outcome FROM check_run WHERE id = :id").param("id", run).query(String.class).single())
                .isEqualTo("changed");

        long failedRun = store.startCheckRun(realm, T0.plusSeconds(600));
        store.finishCheckRun(failedRun, T0.plusSeconds(601), CheckOutcome.FAILED, null, "Keycloak is not reachable");
        assertThat(jdbc.sql("SELECT error_message FROM check_run WHERE id = :id").param("id", failedRun)
                .query(String.class).single()).isEqualTo("Keycloak is not reachable");
    }

    @Test
    void theSchemaRejectsUnknownOutcomesAndKeepsSnapshotAndChangeTogether() {
        long realm = store.realmId(SERVER, "pg-constraints", T0);
        long run = store.startCheckRun(realm, T0);

        assertThatThrownBy(() -> jdbc.sql("UPDATE check_run SET outcome = 'skipped' WHERE id = :id").param("id", run).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        long before = jdbc.sql("SELECT COUNT(*) FROM snapshot").query(Long.class).single();
        assertThatThrownBy(() -> store.saveSnapshot(realm, T0, CanonicalSnapshot.of(CanonicalJson.parse("{}")), 987654L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM snapshot").query(Long.class).single()).isEqualTo(before);
    }

    @Test
    void problemsAndTheOutboxWorkOnPostgres() {
        List<JsonNode> events = new ArrayList<>();
        KeycloakAdminApi api = request -> {
            ArrayNode page = JsonNodeFactory.instance.arrayNode();
            if (request.query().get("first").equals("0")) {
                events.forEach(page::add);
            }
            return page;
        };
        AtomicReference<JsonNode> realm = new AtomicReference<>(raw(false));
        ChangeAnalyzer analyzer = new ChangeAnalyzer(target, new AdminEventReader(api), analysisStore, FreeRules.all(),
                Set.of("mail"), Clock.systemUTC());
        SnapshotRecorder recorder = new SnapshotRecorder(target, () -> realm.get().deepCopy(),
                new RealmNormalizer(SecretMasker.keyNamesOnly()), store, Clock.systemUTC(), analyzer);

        assertThat(recorder.check().orElseThrow().firstSnapshot()).isTrue();
        long realmId = jdbc.sql("SELECT realm_id FROM snapshot ORDER BY id DESC LIMIT 1").query(Long.class).single();
        realm.set(raw(true));
        events.add(CanonicalJson.parse("""
                {"id": "pg-e1", "time": %d, "operationType": "CREATE", "resourceType": "REALM_SCOPE_MAPPING",
                 "resourcePath": "client-scopes/roles-uuid/scope-mappings/realm",
                 "authDetails": {"realmId": "master", "clientId": "admin-cli-uuid", "userId": "u", "ipAddress": "192.0.2.1"}}
                """.formatted(System.currentTimeMillis())));
        assertThat(recorder.check().orElseThrow().analysis()).isEqualTo(
                "2 change items, admin events read, problems opened 1, resolved 0");
        realm.set(raw(false));
        assertThat(recorder.check().orElseThrow().analysis()).endsWith("problems opened 0, resolved 1");
        realm.set(raw(true));
        assertThat(recorder.check().orElseThrow().analysis()).endsWith("problems opened 1, resolved 0");

        assertThat(jdbc.sql("SELECT state FROM problem WHERE realm_id = :realm ORDER BY id").param("realm", realmId)
                .query(String.class).list()).containsExactly("resolved", "open");
        assertThat(analysisStore.openProblems(realmId)).singleElement().satisfies(problem -> {
            assertThat(problem.subjectKey()).isEqualTo("clientScope:roles|realmRole:SALES_MANAGER");
            assertThat(problem.causePaths()).containsExactly("/clientScopes/roles/scopeMappings/realm");
        });
        assertThat(jdbc.sql("SELECT COUNT(*) FROM change_event").query(Long.class).single()).isPositive();
        assertThat(analysisStore.resourceIndex(jdbc.sql("SELECT MAX(id) FROM snapshot").query(Long.class).single())
                .path("roles-uuid")).contains(List.of("clientScopes", "roles"));

        List<PendingNotification> due = outbox.due("mail", Instant.now().plusSeconds(1), 10);
        assertThat(due).extracting(notification -> notification.kind().code()).containsExactly("opened", "opened");
        outbox.markSent(due.get(0).id(), Instant.now());
        assertThat(outbox.due("mail", Instant.now().plusSeconds(1), 10)).extracting(notification -> notification.kind().code())
                .containsExactly("resolved", "opened");

        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_at)
                        SELECT realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix, resolve_data,
                            'open', 1, opened_change_id, opened_snapshot_id, opened_at FROM problem WHERE state = 'open'""")
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.sql("SELECT resolution FROM problem WHERE realm_id = :realm ORDER BY id").param("realm", realmId)
                .query(String.class).list()).containsExactly("fixed", null);
        long openedBy = jdbc.sql("SELECT opened_change_id FROM problem WHERE realm_id = :realm AND state = 'open'")
                .param("realm", realmId).query(Long.class).single();
        long changes = jdbc.sql("SELECT COUNT(*) FROM change WHERE realm_id = :realm").param("realm", realmId)
                .query(Long.class).single();
        Instant from = Instant.parse("2000-01-01T00:00:00Z");
        assertThat(canaryStore.likelyCause(realmId, from, Instant.now().plusSeconds(60)).orElseThrow().changeId())
                .isEqualTo(openedBy);
        assertThat(canaryStore.changeCount(realmId, from, Instant.now().plusSeconds(60))).isEqualTo(changes).isPositive();
        long latestChange = jdbc.sql("SELECT MAX(id) FROM change").query(Long.class).single();
        assertThat(analysisStore.pendingChanges(realmId, ChangeAnalyzer.MAX_ATTEMPTS)).isEmpty();
        assertThat(analysisStore.analysisFailed(latestChange, Instant.now(), "simulated")).isEqualTo(1);
        assertThat(analysisStore.pendingChanges(realmId, ChangeAnalyzer.MAX_ATTEMPTS)).containsExactly(latestChange);
        assertThat(analysisStore.storedChange(latestChange)).hasValueSatisfying(change ->
                assertThat(change.index().path("roles-uuid")).contains(List.of("clientScopes", "roles")));
        long open = analysisStore.openProblems(realmId).getFirst().id();
        assertThat(analysisStore.acceptProblems(realmId, List.of(open), Instant.now())).containsExactly(open);
        assertThat(analysisStore.openProblems(realmId)).isEmpty();
    }

    @Test
    void canaryRunsAndTheirProblemsWorkOnPostgres() {
        long realm = store.realmId(SERVER, "pg-canary", T0);
        Finding finding = new Finding("token-canary", Severity.DANGER, "canary:canarealm-canary", "Token canary failed",
                "explanation", "fix", List.of(), JsonNodeFactory.instance.objectNode().put("clientId", "canarealm-canary"));
        ChatSummary chat = new ChatSummary("DANGER", "pg-canary", "Token canary failed", "What failed",
                List.of("realm_access is missing from the token"), null, null, null, null, null, "token-canary", 0, T0);
        Alert alert = new Alert(NotificationKind.OPENED, "DANGER realm pg-canary: Token canary failed",
                "problem " + Alert.PROBLEM_ID, chat);
        SavedCanaryRun failed = canaryStore.save(new CanaryRunRecord(realm, "canarealm-canary", T0, T0.plusMillis(90),
                CanaryTrigger.AFTER_CHANGE, CanaryOutcome.FAILED, null, null, 300L, null,
                List.of(new FailedExpectation("realm-access", "realm_access is missing from the token")), List.of(),
                List.of(new NewProblem(finding, List.of(), List.of(new QueuedNotification("telegram", alert))))));
        OpenProblem open = canaryStore.openProblem(realm, "token-canary", "canary:canarealm-canary").orElseThrow();

        assertThat(outbox.due("telegram", T0.plusSeconds(1), 10)).singleElement().satisfies(notification -> {
            assertThat(notification.body()).isEqualTo("problem " + open.id());
            assertThat(notification.chat().problemId()).isEqualTo(open.id());
        });
        SavedCanaryRun passed = canaryStore.save(new CanaryRunRecord(realm, "canarealm-canary", T0.plusSeconds(300),
                T0.plusSeconds(301), CanaryTrigger.SCHEDULED, CanaryOutcome.PASSED, null, null, 300L, null, List.of(),
                List.of(new ResolvedProblem(open, ResolvedProblem.Kind.FIXED, "the token is fine again", List.of())),
                List.of()));
        canaryStore.save(new CanaryRunRecord(realm, "canarealm-canary", T0.plusSeconds(600), T0.plusSeconds(601),
                CanaryTrigger.SCHEDULED, CanaryOutcome.ERROR, CanaryError.UNREACHABLE, "Keycloak is not reachable", null,
                null, List.of(), List.of(), List.of()));

        assertThat(canaryStore.recentRuns(realm, "canarealm-canary", 5)).extracting(run -> run.outcome().code())
                .containsExactly("error", "passed", "failed");
        assertThat(canaryStore.lastRun(realm, "canarealm-canary", CanaryOutcome.PASSED).orElseThrow().id())
                .isEqualTo(passed.runId());
        assertThat(jdbc.sql("SELECT state || ' ' || resolution FROM problem WHERE id = :id").param("id", open.id())
                .query(String.class).single()).isEqualTo("resolved fixed");
        assertThat(jdbc.sql("SELECT opened_canary_run_id FROM problem WHERE id = :id").param("id", open.id())
                .query(Long.class).single()).isEqualTo(failed.runId());
        assertThat(canaryStore.latestChange(realm, T0.minusSeconds(60), T0.plusSeconds(60))).isEmpty();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO canary_run (realm_id, client_id, started_at, finished_at, trigger_kind, outcome)
                        VALUES (:realm, 'c', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'manual', 'passed')""")
                .param("realm", realm).update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static JsonNode raw(boolean broken) {
        JsonNode realm = CanonicalJson.parse("""
                {"realm": {"id": "pg-realm-uuid", "realm": "pg", "accessTokenLifespan": 300, "adminEventsEnabled": true},
                 "clients": [{"id": "web-uuid", "clientId": "shop-web", "defaultClientScopes": ["roles"],
                              "optionalClientScopes": [], "scopeMappings": {}, "roles": []}],
                 "clientScopes": [{"id": "roles-uuid", "name": "roles", "protocolMappers": [], "scopeMappings": {}}],
                 "defaultClientScopes": [{"id": "roles-uuid", "name": "roles"}], "optionalClientScopes": [],
                 "roles": [], "notVisible": ["groups"]}
                """);
        if (broken) {
            ((ArrayNode) realm.path("roles")).addObject().put("id", "r-sales").put("name", "SALES_MANAGER");
            ((ObjectNode) realm.at("/clientScopes/0/scopeMappings")).putArray("realmMappings").addObject()
                    .put("id", "r-sales").put("name", "SALES_MANAGER");
        }
        return realm;
    }

    @Test
    @Order(Integer.MAX_VALUE)
    void theWebInterfaceQueriesAndAcceptingWorkOnPostgres() {
        UiFixtures.Ids ids = UiFixtures.incident(jdbc, target.url().toString(), target.realm());
        long realm = uiQueries.realmId(target.url(), target.realm()).orElseThrow();

        assertThat(realm).isEqualTo(ids.realm());
        assertThat(uiQueries.lastCheck(realm)).get().extracting(UiRows.CheckRun::outcome).isEqualTo("changed");
        assertThat(uiQueries.failedChecksInARow(realm)).isZero();
        assertThat(uiQueries.snapshotCounts(realm).snapshots()).isEqualTo(2);
        assertThat(uiQueries.openCounts(realm)).isEqualTo(new UiRows.ProblemCounts(2, 1));
        assertThat(uiQueries.changesSince(realm, UiFixtures.T0).count()).isEqualTo(1);
        assertThat(uiQueries.channelStats(realm, UiFixtures.T0)).containsExactly(new UiRows.ChannelStats("mail", 1, 0, 0));
        assertThat(uiQueries.openProblems(realm, 10)).extracting(UiRows.Problem::severity)
                .containsExactly("danger", "danger", "warning");
        UiRows.ChangePage changes = uiQueries.changes(realm, 0, 25);
        assertThat(changes.total()).isEqualTo(1);
        assertThat(changes.changes().getFirst().firstSentence()).isEqualTo(UiFixtures.INCIDENT_SENTENCE);
        assertThat(changes.changes().getFirst().who()).isEqualTo("an administrator of another realm");
        assertThat(changes.changes().getFirst().opened()).hasSize(2);
        UiRows.ChangeDetail detail = uiQueries.changeDetail(realm, ids.change()).orElseThrow();
        assertThat(detail.items()).hasSize(3);
        assertThat(detail.items().getFirst().events().getFirst().who()).doesNotContain(UiFixtures.ADMIN_USER_ID)
                .doesNotContain(UiFixtures.ADMIN_IP);
        assertThat(detail.canaryRuns()).hasSize(1);
        for (JdbcUiQueries.ProblemFilter filter : JdbcUiQueries.ProblemFilter.values()) {
            assertThat(uiQueries.problems(realm, filter, 0, 25).total()).isEqualTo(
                    filter == JdbcUiQueries.ProblemFilter.OPEN || filter == JdbcUiQueries.ProblemFilter.ALL ? 3 : 0);
        }
        assertThat(uiQueries.problemDetail(realm, ids.danger(), 20).orElseThrow().causes()).hasSize(1);
        UiRows.ProblemDetail canary = uiQueries.problemDetail(realm, ids.canary(), 20).orElseThrow();
        assertThat(canary.openingRun().failures()).hasSize(2);
        assertThat(canary.likelyCause().id()).isEqualTo(ids.change());
        assertThat(canary.runs().total()).isEqualTo(1);
        assertThat(uiQueries.canaryRuns(realm, "canarealm-canary", 50)).hasSize(1);
        assertThat(uiQueries.canaryRunCount(realm, "canarealm-canary")).isEqualTo(1);
        assertThat(uiQueries.lastTokenLifetime(realm, "canarealm-canary")).isEmpty();
        assertThat(uiQueries.openCanaryProblem(realm)).get().extracting(UiRows.Problem::id).isEqualTo(ids.canary());

        assertThat(analysisStore.acceptProblem(realm, ids.warning(), "admin (administrator password)", "intended",
                UiFixtures.T0.plusSeconds(600))).isTrue();
        assertThat(analysisStore.acceptProblem(realm, ids.warning(), "admin (administrator password)", "again",
                UiFixtures.T0.plusSeconds(601))).isFalse();
        assertThat(uiQueries.problemCounts(realm)).isEqualTo(new UiRows.ProblemFilterCounts(2, 0, 1));
        jdbc.sql("""
                        UPDATE problem SET state = 'resolved', open_marker = NULL, resolution = 'replaced',
                            resolved_change_id = :change, resolved_at = opened_at WHERE id = :id""")
                .param("change", ids.change()).param("id", ids.danger()).update();
        assertThat(uiQueries.problemDetail(realm, ids.danger(), 20).orElseThrow().replacedBy()).isNull();
        assertThat(jdbc.sql("SELECT accepted_by FROM problem WHERE id = :id").param("id", ids.warning())
                .query(String.class).single()).isEqualTo("admin (administrator password)");
    }
}
