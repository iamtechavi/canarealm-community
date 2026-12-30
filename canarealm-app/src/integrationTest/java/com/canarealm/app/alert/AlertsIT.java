// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.KeycloakTestImage;
import com.canarealm.app.snapshot.KeycloakAdmin;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.core.alert.Notifier;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.images.PullPolicy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "canarealm.scheduler.enabled=false",
        "spring.mail.host=127.0.0.1",
        "canarealm.alerts.telegram.enabled=true",
        "canarealm.alerts.telegram.bot-token=" + AlertsIT.BOT_TOKEN,
        "canarealm.alerts.telegram.chat-id=-1001234567890",
        "canarealm.alerts.slack.enabled=true",
        "canarealm.alerts.teams.enabled=true",
        "canarealm.alerts.pagerduty.enabled=true",
        "canarealm.alerts.pagerduty.routing-key=0123456789abcdef0123456789abcdef",
        "spring.datasource.url=jdbc:h2:mem:alerts-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local")
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class AlertsIT {

    static final String BOT_TOKEN = "123456789:AAH-alerts-it-token-abcdefghijklmnop";

    static final ChatStandIn TELEGRAM = ChatStandIn.telegram();
    static final ChatStandIn SLACK = ChatStandIn.slack();
    static final ChatStandIn WORKFLOW = ChatStandIn.answering(202, "");
    static final ChatStandIn EVENTS = ChatStandIn.answering(202, "{\"status\":\"success\"}");

    private static final String INCIDENT_ROLE = "SALES_MANAGER";
    private static final String INCIDENT_SCOPE = "roles";
    private static final String DANGER_SUBJECT =
            "[Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'";
    private static final String FIXED_SUBJECT =
            "[Canarealm] FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'";

    @RegisterExtension
    static final GreenMailExtension MAIL = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort())
            .withPerMethodLifecycle(false);

    @Container
    static final KeycloakContainer KEYCLOAK = new KeycloakContainer(KeycloakTestImage.name())
            .withCopyFileToContainer(MountableFile.forHostPath(labRealmFile()), "/opt/keycloak/data/import/shop-realm.json")
            .withImagePullPolicy(PullPolicy.defaultPolicy())
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(1536L * 1024 * 1024))
            .withRamPercentage(25, 50);

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        registry.add("canarealm.keycloak.url", KEYCLOAK::getAuthServerUrl);
        registry.add("spring.mail.port", () -> MAIL.getSmtp().getPort());
        registry.add("canarealm.alerts.telegram.api-url", TELEGRAM::url);
        registry.add("canarealm.alerts.slack.webhook-url", () -> SLACK.url() + "/services/T0ALERTS/B0ALERTS/alertsitsecret");
        registry.add("canarealm.alerts.teams.webhook-url", () -> WORKFLOW.url() + "/workflows/1/invoke?sig=alertsitsig");
        registry.add("canarealm.alerts.pagerduty.events-url", () -> EVENTS.url() + "/v2/enqueue");
    }

    @AfterAll
    static void stopStandIns() {
        TELEGRAM.close();
        SLACK.close();
        WORKFLOW.close();
        EVENTS.close();
    }

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SnapshotRecorder recorder;

    @Autowired
    private OutboxSender sender;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void theIncidentSendsOneDangerMailAndTheFixOneFixedMailAndUnchangedChecksSendNothing(CapturedOutput output)
            throws Exception {
        KeycloakAdmin shop = new KeycloakAdmin(KEYCLOAK.getAuthServerUrl(), "shop", KEYCLOAK.getAdminUsername(),
                KEYCLOAK.getAdminPassword());
        KeycloakAdmin master = new KeycloakAdmin(KEYCLOAK.getAuthServerUrl(), "master", KEYCLOAK.getAdminUsername(),
                KEYCLOAK.getAdminPassword());
        String adminCliId = master.get("/clients?clientId=admin-cli").get(0).path("id").asString();
        String adminUserId = master.get("/users?username=" + KEYCLOAK.getAdminUsername() + "&exact=true").get(0)
                .path("id").asString();
        assertThat(adminCliId).isNotBlank();

        assertThat(check().firstSnapshot()).isTrue();
        assertThat(sender.runOnce()).isZero();
        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(sender.runOnce()).isZero();
        assertThat(MAIL.getReceivedMessages()).isEmpty();

        shop.breakTokens(INCIDENT_ROLE, INCIDENT_SCOPE);
        CheckResult broken = check();
        assertThat(broken.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(broken.analysis()).isEqualTo("2 change items, admin events read, problems opened 1, resolved 0");
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).hasSize(1);
        MimeMessage danger = MAIL.getReceivedMessages()[0];
        assertThat(danger.getSubject()).isEqualTo(DANGER_SUBJECT);
        assertThat(danger.getAllRecipients()).extracting(Object::toString).containsExactly("secops@lab.local");
        String dangerBody = body(danger);
        assertThat(dangerBody)
                .contains("- Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'")
                .contains("Who: added at ")
                .contains("by an administrator of another realm (usually the master realm), through client id " + adminCliId)
                .contains("Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping")
                .contains("Full scope allowed turned off")
                .contains("realm_access").contains("resource_access")
                .contains("How to fix\nRemove role SALES_MANAGER from the scope mapping of client scope 'roles'")
                .contains("- Realm role SALES_MANAGER was created")
                .contains("snapshot 2 (previous snapshot 1), change 1")
                .doesNotContain(adminUserId);

        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(sender.runOnce()).isZero();
        assertThat(MAIL.getReceivedMessages()).hasSize(1);

        shop.fixTokens(INCIDENT_ROLE, INCIDENT_SCOPE);
        CheckResult fixed = check();
        assertThat(fixed.analysis()).isEqualTo("2 change items, admin events read, problems opened 0, resolved 1");
        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(MAIL.getReceivedMessages()).hasSize(2);
        MimeMessage fixedMail = MAIL.getReceivedMessages()[1];
        assertThat(fixedMail.getSubject()).isEqualTo(FIXED_SUBJECT);
        assertThat(body(fixedMail))
                .contains("- Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles'")
                .contains("Who: removed at ")
                .contains("Admin event: DELETE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping")
                .contains("Closed because role SALES_MANAGER is no longer in the scope mapping of client scope 'roles'")
                .contains("Opened: ").contains("snapshot 3 (previous snapshot 2), change 2");

        assertThat(check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(sender.runOnce()).isZero();
        assertThat(MAIL.getReceivedMessages()).hasSize(2);

        assertThat(jdbc.sql("SELECT state FROM problem").query(String.class).list()).containsExactly("resolved");
        assertThat(jdbc.sql("SELECT kind || ' ' || status FROM notification ORDER BY id").query(String.class).list())
                .containsExactly("opened sent", "resolved sent");
        assertThat(jdbc.sql("SELECT who_status FROM change_item").query(String.class).list()).hasSize(4).containsOnly("found");
        assertThat(jdbc.sql("SELECT DISTINCT auth_client_id FROM change_event").query(String.class).list())
                .containsExactly(adminCliId);
        assertThat(jdbc.sql("SELECT DISTINCT auth_user_id FROM change_event").query(String.class).list())
                .containsExactly(adminUserId);
        assertThat(jdbc.sql("SELECT admin_events FROM change ORDER BY id").query(String.class).list())
                .containsExactly("read", "read");

        List<String> secrets = labSecrets();
        assertThat(secrets).contains(target.reader().clientSecret(), target.canary().clientSecret());
        List<String> stored = new ArrayList<>();
        for (String table : List.of("change_item", "change_event", "problem", "notification", "change")) {
            for (Map<String, Object> row : jdbc.sql("SELECT * FROM " + table).query().listOfRows()) {
                stored.add(row.toString());
            }
        }
        for (MimeMessage message : MAIL.getReceivedMessages()) {
            stored.add(GreenMailUtil.getWholeMessage(message));
            stored.add(body(message));
        }
        for (String text : stored) {
            assertThat(text).doesNotContain(secrets);
        }
        for (MimeMessage message : MAIL.getReceivedMessages()) {
            assertThat(GreenMailUtil.getWholeMessage(message) + body(message)).doesNotContain(adminUserId,
                    "\"composite\":false");
        }
        String applicationLog = output.getAll().lines().filter(line -> !line.contains("(UserManager:"))
                .collect(Collectors.joining("\n"));
        assertThat(applicationLog).doesNotContain(target.reader().clientSecret(), target.canary().clientSecret(),
                "secops@lab.local", BOT_TOKEN, "alertsitsecret");

        assertThat(TELEGRAM.requests()).isEmpty();
        assertThat(SLACK.requests()).isEmpty();
        assertThat(WORKFLOW.requests()).isEmpty();
        assertThat(EVENTS.requests()).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM canary_run").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT DISTINCT channel FROM notification").query(String.class).list()).containsExactly("mail");
        assertThat(context.getBeansOfType(Notifier.class)).hasSize(1);
        assertThat(context.getBeansOfType(OutboxSender.class)).containsOnlyKeys("mailOutboxSender");
        assertThat(context.getBean(AlertChannels.class).names()).containsExactly("mail");
        assertThat(context.getBean(ProStatusSource.class).current().installed()).isFalse();
        assertThat(applicationLog)
                .contains("Canarealm Pro features are not part of this build: no Pro module is present")
                .contains("canarealm.alerts.telegram.enabled is true, but this build has no Pro module, so the setting"
                        + " has no effect")
                .contains("canarealm.alerts.slack.enabled is true, but this build has no Pro module, so the setting"
                        + " has no effect")
                .contains("canarealm.alerts.teams.enabled is true, but this build has no Pro module, so the setting"
                        + " has no effect")
                .contains("canarealm.alerts.pagerduty.enabled is true, but this build has no Pro module, so the"
                        + " setting has no effect");
    }

    private static String body(MimeMessage message) throws Exception {
        return message.getContent().toString().replace("\r\n", "\n");
    }

    private CheckResult check() {
        CheckResult result = recorder.check().orElseThrow();
        assertThat(result.errorMessage()).isNull();
        return result;
    }

    private static List<String> labSecrets() throws IOException {
        JsonNode realm = CanonicalJson.parse(Files.readString(labRealmFile()));
        List<String> secrets = new ArrayList<>();
        secrets.addAll(realm.findValuesAsString("secret"));
        secrets.addAll(realm.findValuesAsString("value"));
        return secrets;
    }

    private static Path labRealmFile() {
        String file = System.getProperty("canarealm.lab-realm-file");
        if (file == null || !Files.isRegularFile(Path.of(file))) {
            throw new IllegalStateException("system property canarealm.lab-realm-file must point to shop-realm.json"
                    + " (set by the integrationTest task)");
        }
        return Path.of(file);
    }
}
