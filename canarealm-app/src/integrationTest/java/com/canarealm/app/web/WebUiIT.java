// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.KeycloakTestImage;
import com.canarealm.app.alert.OutboxSender;
import com.canarealm.app.check.CheckRunner;
import com.canarealm.app.snapshot.KeycloakAdmin;
import com.canarealm.core.snapshot.CanonicalJson;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "canarealm.scheduler.enabled=false",
        "spring.mail.host=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:web-ui-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local")
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class WebUiIT {

    private static final String ADMIN_PASSWORD = "canarealm-admin-lab-password";
    private static final String SCOPE_TITLE = "Role SALES_MANAGER was added to client scope 'roles'";

    @RegisterExtension
    static final GreenMailExtension MAIL = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort())
            .withPerMethodLifecycle(false);

    @Container
    static final KeycloakContainer KEYCLOAK = new KeycloakContainer(KeycloakTestImage.name())
            .withCopyFileToContainer(MountableFile.forHostPath(realmFile("canarealm.lab-realm-file")),
                    "/opt/keycloak/data/import/shop-realm.json")
            .withImagePullPolicy(PullPolicy.defaultPolicy())
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(1536L * 1024 * 1024))
            .withRamPercentage(25, 50);

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        registry.add("canarealm.keycloak.url", KEYCLOAK::getAuthServerUrl);
        registry.add("spring.mail.port", () -> MAIL.getSmtp().getPort());
    }

    @LocalServerPort
    private int port;

    @Autowired
    private CheckRunner checks;

    @Autowired
    private List<OutboxSender> senders;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void theWholeIncidentIsShownOnThePagesOfASignedInAdministratorAndAcceptingAWarningSendsNoFixedAlert(
            CapturedOutput output) throws Exception {
        KeycloakAdmin shop = new KeycloakAdmin(KEYCLOAK.getAuthServerUrl(), "shop", KEYCLOAK.getAdminUsername(),
                KEYCLOAK.getAdminPassword());
        Browser browser = new Browser("http://localhost:" + port);

        HttpResponse<String> anonymous = browser.get("/");
        assertThat(anonymous.statusCode()).isEqualTo(302);
        assertThat(Browser.location(anonymous)).endsWith("/login");
        assertThat(browser.get("/actuator/health").statusCode()).isEqualTo(200);
        HttpResponse<String> signedIn = browser.signIn("admin", ADMIN_PASSWORD);
        assertThat(signedIn.statusCode()).isEqualTo(302);
        assertThat(signedIn.headers().allValues("Set-Cookie")).anySatisfy(cookie -> assertThat(cookie)
                .startsWith("CANAREALM_SESSION=").contains("HttpOnly").contains("SameSite=Lax"));

        checks.run();
        assertThat(page(browser, "/")).contains("All clear. The first snapshot is saved.")
                .contains("Not in this build").containsOnlyOnce("site-banner");

        shop.breakTokens("SALES_MANAGER", "roles");
        checks.run();
        long change = jdbc.sql("SELECT MAX(id) FROM change").query(Long.class).single();
        long scopeProblem = problemId("scope-mapping", "danger");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM problem WHERE rule_id = 'token-canary'").query(Long.class).single())
                .isZero();

        assertThat(page(browser, "/")).contains("Action needed: 1 DANGER problem is open.")
                .doesNotContain("The token canary failed").contains(escaped(SCOPE_TITLE));
        String changePage = page(browser, "/changes/" + change);
        assertThat(changePage)
                .contains("Role SALES_MANAGER was added to the realm scope mapping of client scope &#39;roles&#39;")
                .contains("Who: added at ").contains("by an administrator of another realm")
                .contains("Admin event: <code>CREATE REALM_SCOPE_MAPPING on client scope &#39;roles&#39; &gt; realm scope"
                        + " mapping</code>")
                .contains("clientScopes › roles › scopeMappings › realm")
                .contains("<span class=\"visually-hidden\">Removed: </span><code>        &quot;realm&quot;: []</code>")
                .contains("<span class=\"visually-hidden\">Added: </span><code>          &quot;SALES_MANAGER&quot;</code>")
                .contains(jdbc.sql("SELECT hash FROM snapshot ORDER BY id").query(String.class).list().stream()
                        .map(hash -> "<code>" + hash.substring(0, 12) + "</code>").toArray(String[]::new));
        String problemPage = page(browser, "/problems/" + scopeProblem);
        assertThat(problemPage).contains("<h1>" + escaped(SCOPE_TITLE) + "</h1>").contains("Why it matters")
                .contains("How to fix").contains("Remove role SALES_MANAGER from the scope mapping of client scope")
                .contains("Is this change intended?");
        assertThat(page(browser, "/canary")).contains("Not in this build")
                .contains("This build of Canarealm has no Pro module");
        sendAll();
        assertThat(MAIL.getReceivedMessages()).hasSize(1);
        String notificationsPage = page(browser, "/problems/" + scopeProblem);
        assertThat(notificationsPage).contains("<strong class=\"badge badge-ok\">Sent</strong>");

        shop.breakTokens("PHONE_AUDITOR", "phone");
        checks.run();
        long warning = problemId("scope-mapping", "warning");
        long before = jdbc.sql("SELECT COUNT(*) FROM notification").query(Long.class).single();
        String form = page(browser, "/problems/" + warning + "/accept");
        HttpResponse<String> accepted = browser.post("/problems/" + warning + "/accept",
                Map.of("reason", "Intended for the phone audit (OPS-7)", "_csrf", Browser.csrf(form)));
        assertThat(accepted.statusCode()).isEqualTo(302);
        assertThat(Browser.location(accepted)).endsWith("/problems/" + warning);
        assertThat(page(browser, "/problems/" + warning)).contains("was accepted and closed. No &quot;fixed&quot; alert is"
                + " sent.").contains("ACCEPTED").contains("by <strong>admin (administrator password)</strong>")
                .contains("Intended for the phone audit (OPS-7)");
        shop.fixTokens("PHONE_AUDITOR", "phone");
        checks.run();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notification WHERE problem_id = :id AND kind = 'resolved'")
                .param("id", warning).query(Long.class).single()).isZero();

        shop.fixTokens("SALES_MANAGER", "roles");
        checks.run();
        assertThat(jdbc.sql("SELECT id || ' ' || resolution FROM problem ORDER BY id").query(String.class).list())
                .containsExactly(scopeProblem + " fixed", warning + " accepted");
        assertThat(page(browser, "/")).contains("All clear: no open problems.");
        sendAll();
        assertThat(MAIL.getReceivedMessages()).hasSize(3);
        List<String> subjects = new ArrayList<>();
        for (var message : MAIL.getReceivedMessages()) {
            subjects.add(message.getSubject());
        }
        assertThat(subjects).filteredOn(subject -> subject.startsWith("[Canarealm] FIXED")).hasSize(1)
                .noneMatch(subject -> subject.contains("PHONE_AUDITOR"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notification").query(Long.class).single()).isEqualTo(before + 1);

        List<String> pages = List.of(page(browser, "/"), page(browser, "/changes"), changePage, problemPage,
                page(browser, "/problems?state=all"), page(browser, "/settings"), page(browser, "/canary"));
        List<String> forbidden = new ArrayList<>(secrets());
        forbidden.addAll(jdbc.sql("SELECT auth_user_id FROM change_event WHERE auth_user_id IS NOT NULL")
                .query(String.class).list());
        forbidden.addAll(jdbc.sql("SELECT auth_ip_address FROM change_event WHERE auth_ip_address IS NOT NULL")
                .query(String.class).list());
        forbidden.add(ADMIN_PASSWORD);
        forbidden.add("canarealm-ui-lab-secret");
        for (String html : pages) {
            assertThat(html).doesNotContain(forbidden.toArray(String[]::new)).doesNotContain("eyJ");
        }
        String log = output.getAll().lines().filter(line -> !line.contains("(UserManager:"))
                .collect(Collectors.joining("\n"));
        assertThat(log).contains("was accepted in the web interface by admin (administrator password)")
                .doesNotContain("Intended for the phone audit");
    }

    private long problemId(String rule, String severity) {
        return jdbc.sql("SELECT id FROM problem WHERE rule_id = :rule AND severity = :severity AND state = 'open'")
                .param("rule", rule).param("severity", severity).query(Long.class).single();
    }

    private void sendAll() throws InterruptedException {
        for (OutboxSender sender : senders) {
            sender.runOnce();
        }
        Thread.sleep(300);
    }

    private static String page(Browser browser, String path) {
        HttpResponse<String> response = browser.get(path);
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }

    private static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static List<String> secrets() throws IOException {
        JsonNode realm = CanonicalJson.parse(Files.readString(realmFile("canarealm.lab-realm-file")));
        List<String> secrets = new ArrayList<>(realm.findValuesAsString("secret"));
        secrets.addAll(realm.findValuesAsString("value"));
        return secrets;
    }

    private static Path realmFile(String property) {
        String file = System.getProperty(property);
        if (file == null || !Files.isRegularFile(Path.of(file))) {
            throw new IllegalStateException("system property " + property + " must point to a realm file (set by the"
                    + " integrationTest task)");
        }
        return Path.of(file);
    }
}
