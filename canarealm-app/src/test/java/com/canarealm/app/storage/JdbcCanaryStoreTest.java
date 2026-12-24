// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.keycloak.MutableClock;
import com.canarealm.core.alert.Alert;
import com.canarealm.core.alert.ChatSummary;
import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.analysis.NewProblem;
import com.canarealm.core.analysis.QueuedNotification;
import com.canarealm.core.analysis.ResolvedProblem;
import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryOutcome;
import com.canarealm.core.canary.CanaryRunRecord;
import com.canarealm.core.canary.CanaryTrigger;
import com.canarealm.core.canary.FailedExpectation;
import com.canarealm.core.canary.RecentChange;
import com.canarealm.core.canary.SavedCanaryRun;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SnapshotRecorder;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class JdbcCanaryStoreTest {

    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", "reader-secret-for-canary-store"),
            new ClientCredentials("canarealm-canary", "canary-secret-for-canary-store"), Duration.ofMinutes(5));
    private static final String CLIENT = "canarealm-canary";
    private static final String SUBJECT = "canary:canarealm-canary";

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcCanaryStore store = database.canaryStore();
    private final MutableClock clock = new MutableClock();
    private final AtomicReference<JsonNode> realm = new AtomicReference<>(ShopRealm.pristine());
    private final List<JsonNode> events = new ArrayList<>();
    private final KeycloakAdminApi api = request -> {
        long from = Long.parseLong(request.query().get("dateFrom"));
        long to = Long.parseLong(request.query().get("dateTo"));
        ArrayNode page = JsonNodeFactory.instance.arrayNode();
        if (Long.parseLong(request.query().get("first")) == 0) {
            events.stream().filter(event -> event.path("time").asLong() >= from && event.path("time").asLong() <= to)
                    .forEach(page::add);
        }
        return page;
    };
    private final SnapshotRecorder recorder = new SnapshotRecorder(TARGET, () -> realm.get().deepCopy(),
            new RealmNormalizer(new SecretMasker(List.of())), database.store(), clock,
            new ChangeAnalyzer(TARGET, new AdminEventReader(api), database.analysisStore(), FreeRules.all(),
                    Set.of("mail", "telegram"), clock));
    private final long realmId = store.realmId(TARGET.url(), TARGET.realm(), clock.instant());

    @AfterEach
    void close() {
        database.close();
    }

    private CheckResult check() {
        clock.advance(Duration.ofMinutes(1));
        return recorder.check().orElseThrow();
    }

    private SavedCanaryRun save(CanaryOutcome outcome, List<FailedExpectation> failures, List<ResolvedProblem> resolved,
            List<NewProblem> opened, Long likelyChangeId) {
        clock.advance(Duration.ofSeconds(30));
        return store.save(new CanaryRunRecord(realmId, CLIENT, clock.instant(), clock.instant().plusMillis(80),
                CanaryTrigger.SCHEDULED, outcome, outcome == CanaryOutcome.ERROR ? CanaryError.UNREACHABLE : null,
                outcome == CanaryOutcome.ERROR ? "Keycloak is not reachable" : null,
                outcome == CanaryOutcome.ERROR ? null : 300L, likelyChangeId, failures, resolved, opened));
    }

    private static NewProblem danger(String channel) {
        Finding finding = new Finding("token-canary", Severity.DANGER, SUBJECT, "Token canary failed for client"
                + " 'canarealm-canary': realm_access is missing from the token", "explanation", "fix", List.of(),
                JsonNodeFactory.instance.objectNode().put("clientId", CLIENT));
        ChatSummary chat = new ChatSummary("DANGER", "shop", finding.title(), "What failed",
                List.of("realm_access is missing from the token"), null, "cause", null, "fix", null, "token-canary", 0,
                Instant.parse("2026-12-20T10:05:00Z"));
        Alert alert = new Alert(NotificationKind.OPENED, "DANGER realm shop: " + finding.title(), "body problem "
                + Alert.PROBLEM_ID, chat);
        return new NewProblem(finding, List.of(), List.of(new QueuedNotification(channel, alert)));
    }

    private OpenProblem openCanaryProblem() {
        return store.openProblem(realmId, "token-canary", SUBJECT).orElseThrow();
    }

    @Test
    void runsAreListedNewestFirstAndByOutcome() {
        save(CanaryOutcome.PASSED, List.of(), List.of(), List.of(), null);
        save(CanaryOutcome.ERROR, List.of(), List.of(), List.of(), null);
        SavedCanaryRun third = save(CanaryOutcome.ERROR, List.of(), List.of(), List.of(), null);

        assertThat(store.recentRuns(realmId, CLIENT, 10)).extracting(run -> run.outcome().code())
                .containsExactly("error", "error", "passed");
        assertThat(store.recentRuns(realmId, CLIENT, 1)).singleElement().satisfies(run ->
                assertThat(run.id()).isEqualTo(third.runId()));
        assertThat(store.lastRun(realmId, CLIENT, CanaryOutcome.PASSED)).get().extracting(run -> run.outcome())
                .isEqualTo(CanaryOutcome.PASSED);
        assertThat(store.firstRun(realmId, CLIENT).orElseThrow().outcome()).isEqualTo(CanaryOutcome.PASSED);
        assertThat(store.recentRuns(realmId, "other-client", 10)).isEmpty();
        assertThat(database.jdbc().sql("SELECT error_kind FROM canary_run ORDER BY id").query(String.class).list())
                .containsExactly(null, "unreachable", "unreachable");
    }

    @Test
    void aFailedRunStoresItsSentencesItsProblemAndTheChatSummaryInOneGo() {
        SavedCanaryRun saved = save(CanaryOutcome.FAILED, List.of(
                new FailedExpectation("realm-access", "realm_access is missing from the token"),
                new FailedExpectation("audience", "audience 'shop-api' is missing from the token")), List.of(),
                List.of(danger("mail"), danger("telegram")).subList(0, 1), null);

        assertThat(saved.openedProblemIds()).hasSize(1);
        assertThat(saved.queuedNotifications()).isEqualTo(1);
        assertThat(database.jdbc().sql("SELECT seq, expectation, sentence FROM canary_failure ORDER BY seq").query()
                .listOfRows()).extracting(row -> row.get("seq") + " " + row.get("expectation") + " " + row.get("sentence"))
                .containsExactly("1 realm-access realm_access is missing from the token",
                        "2 audience audience 'shop-api' is missing from the token");
        Map<String, Object> problem = database.jdbc().sql("SELECT * FROM problem").query().singleRow();
        assertThat(problem).containsEntry("rule_id", "token-canary").containsEntry("severity", "danger")
                .containsEntry("opened_change_id", null).containsEntry("opened_snapshot_id", null)
                .containsEntry("opened_canary_run_id", saved.runId());
        OpenProblem open = openCanaryProblem();
        assertThat(open.severity()).isEqualTo(Severity.DANGER);
        assertThat(open.openedChangeId()).isZero();

        List<PendingNotification> due = database.outbox().due("mail", clock.instant().plusSeconds(60), 10);
        assertThat(due).singleElement().satisfies(notification -> {
            assertThat(notification.body()).isEqualTo("body problem " + open.id());
            assertThat(notification.chat().problemId()).isEqualTo(open.id());
            assertThat(notification.chat().details()).containsExactly("realm_access is missing from the token");
        });
    }

    @Test
    void aReplacedAndAFixedCanaryProblemCloseWithTheirRun() {
        save(CanaryOutcome.ERROR, List.of(), List.of(), List.of(danger("mail")), null);
        OpenProblem warning = openCanaryProblem();
        SavedCanaryRun replacing = save(CanaryOutcome.FAILED, List.of(), List.of(new ResolvedProblem(warning,
                ResolvedProblem.Kind.REPLACED, "replaced by a newer problem", List.of())), List.of(danger("mail")), null);
        OpenProblem danger = openCanaryProblem();
        assertThat(danger.id()).isNotEqualTo(warning.id());

        Alert fixedAlert = new Alert(NotificationKind.RESOLVED, "FIXED realm shop: x", "fixed body", null);
        SavedCanaryRun fixing = save(CanaryOutcome.PASSED, List.of(), List.of(new ResolvedProblem(danger,
                ResolvedProblem.Kind.FIXED, "the token meets every expectation again", List.of(
                        new QueuedNotification("mail", fixedAlert)))), List.of(), null);

        assertThat(fixing.queuedNotifications()).isEqualTo(1);
        assertThat(store.openProblem(realmId, "token-canary", SUBJECT)).isEmpty();
        assertThat(database.jdbc().sql("SELECT resolution, resolved_canary_run_id, resolved_change_id FROM problem ORDER BY id")
                .query().listOfRows()).extracting(row -> row.get("resolution") + " " + row.get("resolved_canary_run_id")
                        + " " + row.get("resolved_change_id"))
                .containsExactly("replaced " + replacing.runId() + " null", "fixed " + fixing.runId() + " null");
        assertThat(database.jdbc().sql("SELECT kind || ' ' || COALESCE(chat_json, '-') FROM notification ORDER BY id")
                .query(String.class).list()).hasSize(3).last().isEqualTo("resolved -");
    }

    @Test
    void theLatestChangeNamesTheProblemItOpenedAndWhoMadeIt() {
        Instant before = clock.instant();
        check();
        realm.set(ShopRealm.broken());
        clock.advance(Duration.ofSeconds(20));
        ShopRealm.breakEvents(clock.instant()).forEach(events::add);
        CheckResult broken = check();
        assertThat(broken.analysis()).contains("problems opened 1");

        RecentChange change = store.latestChange(realmId, before, clock.instant()).orElseThrow();

        assertThat(change.changeId()).isEqualTo(broken.changeId());
        assertThat(change.detectedAt()).isAfter(before);
        assertThat(change.sentences()).containsExactly(
                "Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'",
                "Realm role SALES_MANAGER was created");
        assertThat(change.problem()).isNotNull();
        assertThat(change.problem().title()).isEqualTo("Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(change.problem().severity()).isEqualTo(Severity.DANGER);
        assertThat(change.problem().open()).isTrue();
        assertThat(change.problem().suggestedFix()).startsWith("Remove role SALES_MANAGER");
        assertThat(change.whoLines()).first().asString().startsWith("Who: added at ")
                .contains("through client id " + ShopRealm.MASTER_CLIENT_ID);
        assertThat(String.join("\n", change.whoLines())).doesNotContain(ShopRealm.MASTER_USER_ID, ShopRealm.ADMIN_IP);
        assertThat(store.latestChange(realmId, clock.instant(), clock.instant().plusSeconds(60))).isEmpty();
    }

    @Test
    void theLikelyCausePrefersAChangeWhoseDangerIsStillOpenOverANewerHarmlessOne() {
        Instant before = clock.instant();
        check();
        realm.set(ShopRealm.broken());
        clock.advance(Duration.ofSeconds(20));
        ShopRealm.breakEvents(clock.instant()).forEach(events::add);
        CheckResult broken = check();
        ObjectNode longer = ShopRealm.broken();
        ((ObjectNode) longer.path("realm")).put("accessTokenLifespan", 600);
        realm.set(longer);
        clock.advance(Duration.ofSeconds(20));
        CheckResult harmless = check();
        assertThat(harmless.changeId()).isGreaterThan(broken.changeId());

        assertThat(store.latestChange(realmId, before, clock.instant()).orElseThrow().changeId())
                .isEqualTo(harmless.changeId());
        RecentChange cause = store.likelyCause(realmId, before, clock.instant()).orElseThrow();
        assertThat(cause.changeId()).isEqualTo(broken.changeId());
        assertThat(cause.problem().title()).isEqualTo("Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(store.changeCount(realmId, before, clock.instant())).isEqualTo(2);
        assertThat(store.changeCount(realmId, clock.instant(), clock.instant().plusSeconds(60))).isZero();
        assertThat(store.likelyCause(realmId, broken.finishedAt(), clock.instant()).orElseThrow().changeId())
                .isEqualTo(harmless.changeId());
    }

    @Test
    void canaryProblemsStayOpenWhileTheRealmChanges() {
        check();
        save(CanaryOutcome.FAILED, List.of(), List.of(), List.of(danger("mail")), null);
        realm.set(ShopRealm.broken());
        ShopRealm.breakEvents(clock.instant().plusSeconds(10)).forEach(events::add);

        CheckResult changed = check();

        assertThat(changed.analysis()).isEqualTo("2 change items, admin events read, problems opened 1, resolved 0");
        assertThat(store.openProblem(realmId, "token-canary", SUBJECT)).isPresent();
        assertThat(database.analysisStore().openProblems(realmId)).extracting(OpenProblem::ruleId)
                .containsExactly("token-canary", "scope-mapping");
    }

    @Test
    void theDatabaseRefusesAnInconsistentRun() {
        assertThatThrownBy(() -> database.jdbc().sql("""
                        INSERT INTO canary_run (realm_id, client_id, started_at, finished_at, trigger_kind, outcome)
                        VALUES (:realmId, 'c', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'scheduled', 'error')""")
                .param("realmId", realmId).update()).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> database.jdbc().sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_at)
                        VALUES (:realmId, 'r', 's', 'danger', 't', 'e', 'f', '{}', 'open', 1, CURRENT_TIMESTAMP)""")
                .param("realmId", realmId).update()).isInstanceOf(DataIntegrityViolationException.class);
    }
}
