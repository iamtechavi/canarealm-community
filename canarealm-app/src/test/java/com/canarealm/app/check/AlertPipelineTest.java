// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.alert.AlertProperties;
import com.canarealm.app.alert.MailNotifier;
import com.canarealm.app.alert.OutboxSender;
import com.canarealm.app.keycloak.MutableClock;
import com.canarealm.app.storage.H2TestDatabase;
import com.canarealm.app.storage.ShopRealm;
import com.canarealm.core.alert.RetryPolicy;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SecretRedactor;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.MimeMessage;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

class AlertPipelineTest {

    @RegisterExtension
    static final GreenMailExtension MAIL = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

    private static final String READER_SECRET = "reader-secret-for-pipeline-tests";
    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", READER_SECRET),
            new ClientCredentials("canarealm-canary", "canary-secret-for-pipeline-tests"), Duration.ofMinutes(5));
    private static final AlertProperties.Mail MAIL_SETTINGS = new AlertProperties.Mail(true, "canarealm@lab.local",
            List.of("secops@lab.local"), "[Canarealm]");

    private final H2TestDatabase database = new H2TestDatabase();
    private final MutableClock clock = new MutableClock();
    private final AtomicReference<JsonNode> realm = new AtomicReference<>(ShopRealm.pristine());
    private final List<JsonNode> keycloakEvents = new ArrayList<>();
    private final List<String> eventRequests = new ArrayList<>();
    private final KeycloakAdminApi api = request -> {
        eventRequests.add(request.toString());
        long from = Long.parseLong(request.query().get("dateFrom"));
        long to = Long.parseLong(request.query().get("dateTo"));
        ArrayNode page = JsonNodeFactory.instance.arrayNode();
        keycloakEvents.stream().filter(event -> event.path("time").asLong() >= from && event.path("time").asLong() <= to)
                .sorted((a, b) -> Long.compare(b.path("time").asLong(), a.path("time").asLong()))
                .skip(Long.parseLong(request.query().get("first"))).limit(Long.parseLong(request.query().get("max")))
                .forEach(page::add);
        return page;
    };
    private SnapshotRecorder recorder;
    private OutboxSender sender;

    @BeforeEach
    void wire() {
        ChangeAnalyzer analyzer = new ChangeAnalyzer(TARGET, new AdminEventReader(api), database.analysisStore(),
                FreeRules.all(), Set.of(AlertProperties.MAIL_CHANNEL), clock);
        recorder = new SnapshotRecorder(TARGET, () -> realm.get().deepCopy(),
                new RealmNormalizer(new SecretMasker(List.of(READER_SECRET))), database.store(), clock, analyzer);
        sender = sender(MAIL.getSmtp().getPort());
    }

    private OutboxSender sender(int port) {
        JavaMailSenderImpl mail = new JavaMailSenderImpl();
        mail.setHost("127.0.0.1");
        mail.setPort(port);
        mail.getJavaMailProperties().put("mail.smtp.connectiontimeout", "2000");
        mail.getJavaMailProperties().put("mail.smtp.timeout", "2000");
        return new OutboxSender(database.outbox(), new MailNotifier(mail, MAIL_SETTINGS),
                new RetryPolicy(Duration.ofSeconds(30), Duration.ofMinutes(30), 3), 20, clock,
                new SecretRedactor(List.of(READER_SECRET)));
    }

    @AfterEach
    void close() {
        database.close();
    }

    private CheckResult check() {
        clock.advance(Duration.ofMinutes(1));
        CheckResult result = recorder.check().orElseThrow();
        assertThat(result.errorMessage()).isNull();
        return result;
    }

    private void breakTokens() {
        realm.set(ShopRealm.broken());
        clock.advance(Duration.ofSeconds(20));
        ShopRealm.breakEvents(clock.instant()).forEach(keycloakEvents::add);
    }

    private void fixTokens() {
        realm.set(ShopRealm.pristine());
        clock.advance(Duration.ofSeconds(20));
        ShopRealm.fixEvents(clock.instant()).forEach(keycloakEvents::add);
    }

    private List<Map<String, Object>> notifications() {
        return database.jdbc().sql("SELECT * FROM notification ORDER BY id").query().listOfRows();
    }

    @Test
    void theIncidentSendsOneDangerMailAndTheFixOneFixedMail() throws Exception {
        assertThat(check().firstSnapshot()).isTrue();
        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(notifications()).isEmpty();
        assertThat(sender.runOnce()).isZero();

        breakTokens();
        CheckResult broken = check();
        assertThat(broken.analysis()).isEqualTo("2 change items, admin events read, problems opened 1, resolved 0");
        assertThat(eventRequests).singleElement().asString().contains("direction=desc");
        assertThat(database.jdbc().sql("SELECT sentence, who_status FROM change_item ORDER BY seq").query().listOfRows())
                .extracting(row -> row.get("sentence") + " / " + row.get("who_status"))
                .containsExactly("Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles' / found",
                        "Realm role SALES_MANAGER was created / found");
        assertThat(database.jdbc().sql("SELECT operation_type, auth_client_id, auth_user_id, auth_ip_address FROM change_event"
                + " ORDER BY event_time").query().listOfRows()).hasSize(2).allSatisfy(row -> {
                    assertThat(row.get("auth_client_id")).isEqualTo(ShopRealm.MASTER_CLIENT_ID);
                    assertThat(row.get("auth_user_id")).isEqualTo(ShopRealm.MASTER_USER_ID);
                });
        assertThat(database.jdbc().sql("SELECT rule_id, subject_key, severity, state, open_marker FROM problem").query()
                .singleRow()).containsEntry("rule_id", "scope-mapping")
                .containsEntry("subject_key", "clientScope:roles|realmRole:SALES_MANAGER")
                .containsEntry("severity", "danger").containsEntry("state", "open");
        assertThat(notifications()).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("kind", "opened").containsEntry("status", "pending").containsEntry("channel", "mail");
            assertThat(row.get("subject")).isEqualTo("DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'");
        });

        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(notifications()).hasSize(1);

        assertThat(sender.runOnce()).isEqualTo(1);
        MimeMessage danger = MAIL.getReceivedMessages()[0];
        assertThat(danger.getSubject()).isEqualTo("[Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(danger.getFrom()[0].toString()).isEqualTo("canarealm@lab.local");
        assertThat(danger.getAllRecipients()[0].toString()).isEqualTo("secops@lab.local");
        assertThat(danger.getContentType()).startsWith("text/plain").containsIgnoringCase("UTF-8");
        String body = danger.getContent().toString();
        assertThat(body).contains("Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'")
                .contains("Who: added at ")
                .contains("through client id " + ShopRealm.MASTER_CLIENT_ID)
                .contains("Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping")
                .contains("problem 1, rule scope-mapping")
                .contains("Why it matters").contains("How to fix")
                .doesNotContain(ShopRealm.MASTER_USER_ID, ShopRealm.ADMIN_IP, READER_SECRET);
        assertThat(notifications().getFirst()).containsEntry("status", "sent").containsEntry("attempts", 1);
        assertThat(sender.runOnce()).isZero();

        fixTokens();
        CheckResult fixed = check();
        assertThat(fixed.analysis()).isEqualTo("2 change items, admin events read, problems opened 0, resolved 1");
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).hasSize(2);
        MimeMessage fixedMail = MAIL.getReceivedMessages()[1];
        assertThat(fixedMail.getSubject()).isEqualTo("[Canarealm] FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(fixedMail.getContent().toString()).contains("Role SALES_MANAGER was removed from the realm scope mapping")
                .contains("Who: removed at ").contains("Admin event: DELETE REALM_SCOPE_MAPPING")
                .contains("Closed because role SALES_MANAGER is no longer in the scope mapping");
        assertThat(database.jdbc().sql("SELECT state, open_marker, resolved_change_id, resolution FROM problem").query()
                .singleRow()).containsEntry("state", "resolved").containsEntry("open_marker", null)
                .containsEntry("resolved_change_id", 2L).containsEntry("resolution", "fixed");

        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(sender.runOnce()).isZero();
        assertThat(MAIL.getReceivedMessages()).hasSize(2);

        breakTokens();
        check();
        assertThat(database.count("problem")).isEqualTo(2);
        assertThat(database.jdbc().sql("SELECT COUNT(*) FROM problem WHERE state = 'open'").query(Long.class).single()).isOne();
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).hasSize(3);
        for (MimeMessage message : MAIL.getReceivedMessages()) {
            assertThat(GreenMailUtil.getWholeMessage(message) + message.getContent()).doesNotContain(READER_SECRET,
                    "representation",
                    ShopRealm.ADMIN_IP);
        }
    }

    @Test
    void anSmtpOutageNeverBreaksACheckAndTheMailIsRetriedLater() throws Exception {
        OutboxSender broken = sender(closedPort());
        check();
        breakTokens();
        CheckResult result = check();
        assertThat(result.outcome()).isEqualTo(CheckOutcome.CHANGED);

        assertThat(broken.runOnce()).isZero();
        Map<String, Object> pending = notifications().getFirst();
        assertThat(pending).containsEntry("status", "pending").containsEntry("attempts", 1);
        assertThat((String) pending.get("last_error")).startsWith("MailSendException").doesNotContain("@lab.local");
        assertThat(broken.runOnce()).as("not due before the retry delay").isZero();
        assertThat(notifications().getFirst()).containsEntry("attempts", 1);

        clock.advance(Duration.ofSeconds(31));
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).hasSize(1);
        assertThat(notifications().getFirst()).containsEntry("status", "sent").containsEntry("attempts", 2);
    }

    @Test
    void withAdminEventsOffTheMailSaysWhoIsUnknown() throws Exception {
        realm.set(ShopRealm.withAdminEventsOff(ShopRealm.pristine()));
        check();
        realm.set(ShopRealm.withAdminEventsOff(ShopRealm.broken()));

        assertThat(check().analysis()).startsWith("2 change items, admin events off, problems opened 1");
        assertThat(eventRequests).isEmpty();
        sender.runOnce();
        assertThat(MAIL.getReceivedMessages()[0].getContent().toString())
                .contains("Who: unknown, admin events are off in this realm");
        assertThat(database.jdbc().sql("SELECT admin_events FROM change").query(String.class).single()).isEqualTo("off");
    }

    @Test
    void aFailedAnalysisIsRetriedAtTheNextCheckAndTheAlertIsStillSent() throws Exception {
        FlakyAnalysisStore flaky = new FlakyAnalysisStore(database.analysisStore());
        ChangeAnalyzer analyzer = new ChangeAnalyzer(TARGET, new AdminEventReader(api), flaky, FreeRules.all(),
                Set.of(AlertProperties.MAIL_CHANNEL), clock);
        recorder = new SnapshotRecorder(TARGET, () -> realm.get().deepCopy(),
                new RealmNormalizer(new SecretMasker(List.of(READER_SECRET))), database.store(), clock, analyzer);
        check();
        breakTokens();
        flaky.failNextSave();

        CheckResult broken = check();
        assertThat(broken.analysis()).startsWith("analysis failed (attempt 1 of 5, retried at the next check)");
        assertThat(notifications()).isEmpty();

        CheckResult next = check();
        assertThat(next.outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(next.analysis()).isEqualTo("change 1 analysed again: 2 change items, admin events read, problems"
                + " opened 1, resolved 0");
        assertThat(database.jdbc().sql("SELECT analysis_error, analysis_attempts FROM change").query().singleRow())
                .containsEntry("analysis_error", null).containsEntry("analysis_attempts", 1);
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()[0].getSubject()).startsWith("[Canarealm] DANGER realm shop: Role SALES_MANAGER");
        assertThat(check().analysis()).isNull();
    }

    private static int closedPort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
