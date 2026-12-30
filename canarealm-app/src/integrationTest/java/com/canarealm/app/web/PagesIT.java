// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.app.keycloak.KeycloakClock;
import com.canarealm.core.config.KeycloakTarget;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:web-pages-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PagesIT {

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private KeycloakClock keycloakClock;

    private UiFixtures.Ids ids;

    @BeforeEach
    void seed() {
        ids = UiFixtures.incident(jdbc, target.url().toString(), target.realm());
    }

    @Test
    void theDashboardSaysThatActionIsNeededAndListsTheOpenProblems() throws Exception {
        String page = html(get("/"));

        assertThat(page).contains("<title>(2 DANGER) Dashboard · Canarealm · realm shop</title>")
                .contains("Action needed: 2 DANGER problems are open.")
                .contains(escaped(UiFixtures.DANGER_TITLE))
                .contains("href=\"/problems/" + ids.danger() + "\"")
                .contains("Change " + ids.change())
                .contains("hx-get=\"/dashboard/cards?v=").contains("hx-trigger=\"every 30s\"")
                .contains("Stop automatic updates")
                .contains("Problems<span id=\"nav-count\"> <span class=\"count count-danger\"><span>3</span>"
                        + "<span class=\"visually-hidden\"> open, 2 DANGER</span>")
                .contains("<a id=\"card-problems-link\" href=\"/problems\">").contains("Automatic checks are off")
                .contains("Token canary").contains("Not in this build").doesNotContain("Pro feature");
        String off = html(get("/").param("auto", "off"));
        assertThat(off).doesNotContain("hx-get=").contains("Turn automatic updates on");
    }

    @Test
    void theCardsOnlyRefreshTheUpdatedLineWhileNothingChangedAndAnUpdateWithTitleAndCountOtherwise() throws Exception {
        String page = html(get("/"));
        Matcher state = Pattern.compile("/dashboard/cards\\?v=([0-9a-f]+)&amp;b=([0-9a-f]+)").matcher(page);
        assertThat(state.find()).isTrue();

        MockHttpServletResponse same = mvc.perform(get("/dashboard/cards").param("v", state.group(1))
                        .param("b", state.group(2)).header("HX-Request", "true").with(ADMIN))
                .andExpect(status().isOk()).andExpect(header().string("HX-Reswap", "none")).andReturn().getResponse();
        assertThat(same.getContentAsString(StandardCharsets.UTF_8))
                .contains("<p id=\"updated\" class=\"updated\" hx-swap-oob=\"true\">Updated <time")
                .contains("id=\"auto-toggle\"").doesNotContain("<section").doesNotContain("status-live");

        String update = html(get("/dashboard/cards").param("v", "old").param("b", "old").header("HX-Request", "true"));
        assertThat(update).contains("<title>(2 DANGER) Dashboard · Canarealm · realm shop</title>")
                .contains("<span id=\"nav-count\" hx-swap-oob=\"true\"> <span class=\"count count-danger\">")
                .contains("<section id=\"overview\"").contains("<p id=\"updated\" class=\"updated\">")
                .contains("<div id=\"status-live\" hx-swap-oob=\"innerHTML\">Action needed: 2 DANGER problems are open.</div>")
                .doesNotContain("<html");
        assertThat(update.indexOf("<title>")).isLessThan(update.indexOf("<section"));
        String quiet = html(get("/dashboard/cards").param("v", "old").param("b", state.group(2))
                .header("HX-Request", "true"));
        assertThat(quiet).contains("<section id=\"overview\"").doesNotContain("status-live");
    }

    @Test
    void withoutAnUndoModuleThereIsNoUndoAnywhere() throws Exception {
        assertThat(html(get("/changes/" + ids.change()))).doesNotContain("Undo this change").doesNotContain("Undo…")
                .doesNotContain("Undo history");
        assertThat(html(get("/problems/" + ids.danger()))).doesNotContain("Undo…").doesNotContain("undo it");
        assertThat(html(get("/settings"))).doesNotContain("canarealm.undo");
        for (String path : List.of("/changes/" + ids.change() + "/undo", "/changes/" + ids.change() + "/undo/confirm",
                "/undo", "/undo/1")) {
            mvc.perform(get(path).with(ADMIN)).andExpect(status().isNotFound());
        }
        mvc.perform(post("/changes/" + ids.change() + "/undo").param("once", "x").with(ADMIN).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void hugePageNumbersShowAnEmptyPageInsteadOfAnError() throws Exception {
        assertThat(html(get("/problems").param("page", "2000000000"))).contains("<h1>Problems</h1>");
        assertThat(html(get("/changes").param("page", String.valueOf(Integer.MAX_VALUE)))).contains("<h1>Changes</h1>");
    }

    @Test
    void theChangeListShowsTheFirstSentenceWhoAndTheProblemsItOpened() throws Exception {
        String page = html(get("/changes"));

        assertThat(page).contains(escaped(UiFixtures.INCIDENT_SENTENCE) + " and 2 more changes")
                .contains("an administrator of another realm")
                .contains("Opened: <a href=\"/problems/" + ids.danger() + "\">problem " + ids.danger() + "</a>")
                .contains("Baseline: snapshot ");
        assertNothingPrivate(page);
    }

    @Test
    void theChangePageShowsEverySentenceWhoTheAdminEventAndTheSideBySideDiffOfTheRolesScopeMapping() throws Exception {
        String page = html(get("/changes/" + ids.change()));

        assertThat(page).contains("<h1>Change " + ids.change() + "</h1>")
                .contains(escaped(UiFixtures.INCIDENT_SENTENCE))
                .contains("Realm role SALES_MANAGER was created")
                .contains("Who: added at 2026-12-21 06:32:42 UTC by an administrator of another realm")
                .contains("Admin event: <code>CREATE REALM_SCOPE_MAPPING on ")
                .contains("This change opened 2 problems:")
                .contains("Before: snapshot ").contains("After: snapshot ")
                .contains("clientScopes › roles › scopeMappings › realm")
                .contains("<td class=\"del\"><span class=\"mark\" aria-hidden=\"true\">−</span><span class=\"visually-hidden\">Removed: </span><code>        &quot;realm&quot;: []</code></td>")
                .contains("<td class=\"add\"><span class=\"mark\" aria-hidden=\"true\">+</span><span class=\"visually-hidden\">Added: </span><code>          &quot;SALES_MANAGER&quot;</code></td>")
                .contains("roles › SALES_MANAGER")
                .contains("Secrets are masked as <code>**********</code>")
                .contains("Download as a diff file")
                .contains("Token canary runs that name this change");
        assertNothingPrivate(page);
        String unified = html(get("/changes/" + ids.change()).param("view", "unified"));
        assertThat(unified).contains("diff-unified").doesNotContain("diff-split\"");
    }

    @Test
    void theDiffFileIsAPlainUnifiedDiffDownload() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/changes/" + ids.change() + "/diff.txt").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"canarealm-change-"
                        + ids.change() + ".diff\""))
                .andReturn().getResponse();

        assertThat(response.getContentType()).isEqualTo("text/plain;charset=UTF-8");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).startsWith("--- snapshot-")
                .contains("-        \"realm\": []").contains("+          \"SALES_MANAGER\"");
    }

    @Test
    void namesFromKeycloakAreAlwaysEscaped() throws Exception {
        for (String path : List.of("/", "/changes", "/changes/" + ids.change(), "/problems", "/problems?state=all",
                "/problems/" + ids.warning(), "/problems/" + ids.warning() + "/accept")) {
            String page = html(get(path));
            assertThat(page).as(path).doesNotContain(UiFixtures.HOSTILE).doesNotContain("<script>alert");
            if (!path.equals("/changes")) {
                assertThat(page).as(path).contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;quoted&quot;");
            }
        }
    }

    @Test
    void theProblemPageIsWhatTheChatButtonOpensAndExplainsWhyAndHowToFix() throws Exception {
        String page = html(get("/problems/" + ids.danger()));

        assertThat(page).contains("<h1>" + escaped(UiFixtures.DANGER_TITLE) + "</h1>")
                .contains("<strong class=\"badge badge-danger\">DANGER</strong>")
                .contains("<span class=\"badge badge-outline\">OPEN</span>")
                .contains("Why it matters").contains(escaped(UiFixtures.WHY))
                .contains("How to fix").contains(escaped(UiFixtures.FIX))
                .contains("Is this change intended?").contains("href=\"/problems/" + ids.danger() + "/accept\"")
                .contains("<dialog id=\"accept-dialog\"")
                .contains("Opened as DANGER by change " + ids.change() + ".")
                .contains("Other changes in the same snapshot")
                .contains("aria-describedby=\"accept-intro-dialog accept-danger-dialog\"")
                .contains("<p class=\"banner banner-danger\" id=\"accept-danger-dialog\">")
                .doesNotContain("Opened <a href=\"/problems/" + ids.danger() + "\"")
                .contains("<strong class=\"badge badge-ok\">Sent</strong>")
                .contains("Show the e-mail text");
        assertNothingPrivate(page);
        String canary = html(get("/problems/" + ids.canary()));
        assertThat(canary).contains("What failed").contains("realm_access is missing from the token")
                .contains("Likely cause").contains("Token canary runs").contains("Canary run " + ids.canaryRun())
                .contains("href=\"/canary#run-" + ids.canaryRun() + "\"").contains("Is the new token content intended?")
                .contains("aria-describedby=\"accept-intro-dialog accept-danger-dialog accept-canary-dialog\"")
                .contains("The token canary checks again at its next run.");
        mvc.perform(get("/problems/999999").with(ADMIN)).andExpect(status().isNotFound());
        assertThat(html404("/problems/999999")).contains("There is no problem 999999 in this Canarealm.");
    }

    @Test
    void acceptingAProblemClosesItAsAcceptedWithoutQueuingAnyAlert() throws Exception {
        long notifications = count("notification");
        String form = html(get("/problems/" + ids.warning() + "/accept"));
        assertThat(form).contains("Accept problem " + ids.warning() + "?").contains("minlength=\"3\"")
                .contains("maxlength=\"500\"").contains("name=\"_csrf\"").doesNotContain("This is a <strong>DANGER</strong>")
                .doesNotContain("autofocus");

        String rejected = mvc.perform(post("/problems/" + ids.warning() + "/accept").param("reason", "x").with(ADMIN)
                        .with(csrf())).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(rejected).contains("Enter a reason, at least 3 characters.").contains("aria-invalid=\"true\"")
                .contains("autofocus=\"autofocus\"");

        mvc.perform(post("/problems/" + ids.warning() + "/accept").param("reason", "Intended <b>change</b> (OPS-123)")
                        .with(ADMIN).with(csrf()))
                .andExpect(redirectedUrl("/problems/" + ids.warning()))
                .andExpect(result -> assertThat(result.getFlashMap().get("message")).isEqualTo("Problem " + ids.warning()
                        + " was accepted and closed. No \"fixed\" alert is sent."));

        Map<String, Object> row = jdbc.sql("""
                        SELECT state, resolution, accepted_by, accepted_reason, accepted_at, resolved_change_id
                        FROM problem WHERE id = :id""").param("id", ids.warning()).query().singleRow();
        assertThat(row).containsEntry("state", "resolved").containsEntry("resolution", "accepted")
                .containsEntry("accepted_by", "admin (administrator password)")
                .containsEntry("accepted_reason", "Intended <b>change</b> (OPS-123)")
                .containsEntry("resolved_change_id", null);
        assertThat(row.get("accepted_at")).isNotNull();
        assertThat(count("notification")).isEqualTo(notifications);
        String page = html(get("/problems/" + ids.warning()));
        assertThat(page).contains("<strong class=\"badge badge-neutral\">ACCEPTED</strong>")
                .contains("by <strong>admin (administrator password)</strong>")
                .contains("Intended &lt;b&gt;change&lt;/b&gt; (OPS-123)")
                .doesNotContain("Is this change intended?").doesNotContain("<dialog");

        mvc.perform(post("/problems/" + ids.warning() + "/accept").param("reason", "again").with(ADMIN).with(csrf()))
                .andExpect(redirectedUrl("/problems/" + ids.warning()))
                .andExpect(result -> assertThat((String) result.getFlashMap().get("message"))
                        .startsWith("Problem " + ids.warning() + " was already closed (accepted at "));
        mvc.perform(get("/problems/" + ids.warning() + "/accept").with(ADMIN))
                .andExpect(redirectedUrl("/problems/" + ids.warning()));
        assertThat(html(get("/problems").param("state", "accepted"))).contains("Accepted (1)")
                .contains("Problem " + ids.warning());
        assertThat(count("notification")).isEqualTo(notifications);
    }

    @Test
    void theDangerAcceptFormWarnsLoudly() throws Exception {
        assertThat(html(get("/problems/" + ids.danger() + "/accept")))
                .contains("This is a <strong>DANGER</strong> problem: tokens may be missing roles or claims right now.");
    }

    @Test
    void theProblemFiltersCountAndSortTheProblems() throws Exception {
        String open = html(get("/problems"));
        assertThat(open).contains("Open (3)").contains("Fixed or replaced (0)").contains("Accepted (0)").contains("All (3)")
                .contains("aria-current=\"page\">Open (3)");
        assertThat(open.indexOf("Problem " + ids.danger())).isLessThan(open.indexOf("Problem " + ids.warning()));
        assertThat(html(get("/problems").param("state", "resolved"))).contains("No fixed or replaced problems yet.");
    }

    @Test
    void withoutAProModuleTheCanaryPageExplainsThePlaceholder() throws Exception {
        assertThat(html(get("/canary"))).contains("Token canary <span class=\"badge badge-outline\">Not in this build</span>")
                .contains("This build of Canarealm has no Pro module, so the canary is not part of it.")
                .doesNotContain("no Canarealm Pro license");
    }

    @Test
    void theSettingsPageShowsTheEffectiveConfigurationWithoutAnySecret() throws Exception {
        String page = html(get("/settings"));

        assertThat(page).contains("http://localhost:8180").contains("canarealm-reader").contains("canarealm-canary")
                .contains("Set (hidden)").contains("s•••@lab.local").contains("c•••@lab.local")
                .contains("CANAREALM_KEYCLOAK_URL").contains("H2 in memory")
                .contains("Set in the configuration, not encoded ({noop}). Use a bcrypt value")
                .contains("Not in this build: the Pro features come with the official image")
                .contains("Keycloak sign-in").contains("Not in this build")
                .contains("Pro risk rules (pro-rules)").contains("Risk rules")
                .contains("Roles added to client scope mappings (scope-mapping)")
                .contains("Pro risk rules (pro-rules): wildcard redirect URIs, direct grants and the implicit flow")
                .doesNotContain("canarealm.rules.lifetimes.access-token").doesNotContain("Sign-in and roles (sso-and-roles)")
                .doesNotContain("CANAREALM_LICENSE_KEY").doesNotContain("http://localhost:8180/realms/staff")
                .doesNotContain("Public URL")
                .contains("Microsoft Teams").contains("PagerDuty").contains("Prometheus endpoint")
                .doesNotContain("Teams webhook").doesNotContain("PagerDuty routing key")
                .doesNotContain("bearer token required");
        assertThat(page).doesNotContain("canarealm-reader-lab-secret").doesNotContain("canarealm-canary-lab-secret")
                .doesNotContain("canarealm-admin-lab-password").doesNotContain("canarealm-ui-lab-secret")
                .doesNotContain("secops@lab.local");
    }

    @Test
    void theVersionSectionNamesKeycloaksClockOnlyWhenItIsMoreThanAMinuteOff() throws Exception {
        try {
            keycloakClock.observed(KeycloakClock.READER, Instant.now().plus(Duration.ofMinutes(10)).plusSeconds(20));
            assertThat(html(get("/settings"))).contains("Keycloak clock")
                    .contains("10 minutes ahead of this computer, seen in the issue time of Keycloak&#39;s tokens");
            keycloakClock.observed(KeycloakClock.READER, Instant.now().minus(Duration.ofHours(3)));
            assertThat(html(get("/settings"))).contains("3 hours behind this computer");
        } finally {
            keycloakClock.observed(KeycloakClock.READER, Instant.now());
        }
        assertThat(html(get("/settings"))).doesNotContain("Keycloak clock");
    }

    @Test
    void aProblemOfAProRuleWithoutAProModuleSaysItIsNotCheckedAnyMore() throws Exception {
        jdbc.sql("UPDATE problem SET rule_id = 'ssl-not-required' WHERE id = :id").param("id", ids.warning()).update();

        assertThat(html(get("/problems/" + ids.warning()))).contains("Not checked any more.")
                .contains("the Pro risk rules are not part of this build");
        assertThat(html(get("/problems/" + ids.danger()))).doesNotContain("Not checked any more.");
        assertThat(html(get("/problems/" + ids.canary()))).doesNotContain("Not checked any more.");
    }

    @Test
    void theLicensesPageNamesTheVendoredFiles() throws Exception {
        assertThat(html(get("/licenses"))).contains("htmx").contains("2.0.11")
                .contains("/assets/vendor/htmx-2.0.11/LICENSE.txt")
                .contains("Geist and Geist Mono").contains("1.10.0").contains("SIL Open Font License 1.1")
                .contains("/assets/vendor/geist-1.10.0/LICENSE.txt")
                .contains("PrimeIcons").contains("7.0.0").contains("/assets/vendor/primeicons-7.0.0/LICENSE.txt")
                .doesNotContain("Pico");
    }

    @Test
    void everyPageHasTheSameShellWithLandmarksTheActiveItemAndNamedIconButtons() throws Exception {
        Map<String, String> active = Map.of("/", "/", "/changes", "/changes", "/changes/" + ids.change(), "/changes",
                "/problems", "/problems", "/problems/" + ids.danger(), "/problems",
                "/problems/" + ids.warning() + "/accept", "/problems", "/canary", "/canary", "/settings", "/settings",
                "/licenses", "/licenses");
        for (Map.Entry<String, String> entry : active.entrySet()) {
            String path = entry.getKey();
            String page = html(get(path));
            assertThat(page).as(path).contains("<a class=\"skip-link\" href=\"#main\">Skip to main content</a>")
                    .contains("<header class=\"topbar\">").contains("<nav id=\"sidebar\" class=\"sidebar\" aria-label=\"Main\">")
                    .contains("<main id=\"main\" class=\"main\" tabindex=\"-1\"").contains("<footer class=\"site-footer\">")
                    .contains("data-sidebar-toggle aria-controls=\"sidebar\" aria-expanded=\"true\" aria-label=\"Navigation\"")
                    .contains("data-theme-toggle aria-pressed=\"false\" aria-label=\"Dark theme\"")
                    .contains("<form method=\"post\" class=\"signout\" action=\"/logout\">")
                    .contains("<button type=\"submit\" class=\"icon-btn\" aria-label=\"Sign out\"")
                    .doesNotContain("Licensed to").doesNotContain("footer-license")
                    .doesNotContain("class=\"banner site-banner");
            assertThat(page.indexOf("<header class=\"topbar\">")).as(path).isLessThan(page.indexOf("<nav id=\"sidebar\""));
            assertThat(page.indexOf("<nav id=\"sidebar\"")).as(path).isLessThan(page.indexOf("<main id=\"main\""));
            String sidebar = page.substring(page.indexOf("<nav id=\"sidebar\""), page.indexOf("</nav>", page.indexOf("<nav id=\"sidebar\"")));
            assertThat(sidebar.split("aria-current=\"page\"", -1)).as(path).hasSize(2);
            assertThat(sidebar).as(path).contains("<a href=\"" + entry.getValue() + "\" aria-current=\"page\">");
            assertIconButtonsAreNamed(path, page);
            assertNoInlineCode(path, page);
        }
    }

    @Test
    void theSignInPageHasTheSplitLayoutWithoutTheRealmAndWithoutInlineCode() throws Exception {
        String login = mvc.perform(get("/login")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(login).contains("<a class=\"skip-link\" href=\"#main\">Skip to main content</a>")
                .contains("<aside class=\"auth-hero\" aria-label=\"About Canarealm\">")
                .contains("<main id=\"main\" class=\"auth-panel\" tabindex=\"-1\">")
                .contains("The canary for your Keycloak realms.")
                .contains("<svg class=\"auth-motif\" viewBox=\"0 0 520 260\" aria-hidden=\"true\" focusable=\"false\">")
                .contains("data-theme-toggle aria-pressed=\"false\" aria-label=\"Dark theme\"")
                .contains("<h1>Sign in to Canarealm</h1>").contains("name=\"_csrf\"")
                .doesNotContain("realm shop").doesNotContain("localhost:8180").doesNotContain("id=\"sidebar\"");
        assertIconButtonsAreNamed("/login", login);
        assertNoInlineCode("/login", login);
        String signedOut = mvc.perform(get("/login").param("logout", "")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(signedOut).contains("<p class=\"message message-ok\" role=\"status\">You are signed out.</p>");
        String wrong = mvc.perform(get("/login").param("error", "")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(wrong).contains("<p class=\"message message-error\" role=\"alert\">The username or password is wrong.</p>");
    }

    @Test
    void anEmptyDatabaseShowsTheWaitingStates() throws Exception {
        UiFixtures.clear(jdbc);

        assertThat(html(get("/"))).contains("Waiting for the first check.").contains("No open problems.")
                .contains("No changes yet. The first snapshot is the baseline;");
        assertThat(html(get("/changes"))).contains("No snapshot yet. The first check runs shortly after startup.");
        assertThat(html(get("/problems"))).contains("No open problems. Canarealm opens a problem when");
    }

    private static void assertIconButtonsAreNamed(String path, String page) {
        Matcher button = Pattern.compile("<button([^>]*)>(.*?)</button>", Pattern.DOTALL).matcher(page);
        int count = 0;
        while (button.find()) {
            count++;
            String text = button.group(2).replaceAll("<[^>]+>", "").strip();
            if (text.isEmpty()) {
                assertThat(button.group(1)).as(path + ": " + button.group()).contains("aria-label=\"");
            }
            if (button.group(2).contains("<i ")) {
                assertThat(button.group(2)).as(path + ": " + button.group()).contains("aria-hidden=\"true\"");
            }
        }
        assertThat(count).as(path).isPositive();
    }

    private static void assertNoInlineCode(String path, String page) {
        assertThat(page).as(path).doesNotContainPattern("\\sstyle\\s*=").doesNotContainPattern("(?i)<style")
                .doesNotContainPattern("(?i)<script(?![^>]*\\ssrc=)").doesNotContainPattern("(?i)\\son[a-z]+\\s*=")
                .doesNotContain("javascript:").doesNotContainPattern("(src|href|action)=\"(https?:)?//");
    }

    private void assertNothingPrivate(String page) {
        assertThat(page).doesNotContain(UiFixtures.ADMIN_USER_ID).doesNotContain(UiFixtures.ADMIN_IP);
    }

    private long count(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
    }

    private String html(MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = mvc.perform(request.with(ADMIN)).andExpect(status().isOk()).andReturn()
                .getResponse();
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private String html404(String path) throws Exception {
        return mvc.perform(get(path).with(ADMIN)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
