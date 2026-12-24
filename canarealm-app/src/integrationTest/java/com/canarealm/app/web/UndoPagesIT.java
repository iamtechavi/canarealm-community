// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.app.storage.JdbcUndoStore;
import com.canarealm.app.storage.UndoRows;
import com.canarealm.app.web.undo.UndoDesk;
import com.canarealm.app.web.undo.UndoPreview;
import com.canarealm.app.web.undo.UndoRequest;
import com.canarealm.app.web.undo.UndoSubmission;
import com.canarealm.core.config.KeycloakTarget;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:undo-pages-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class UndoPagesIT {

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final String DIGEST = "d".repeat(64);
    private static final Pattern ONCE = Pattern.compile("name=\"once\" value=\"([0-9a-f]{32})\"");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private StubDesk desk;

    @Autowired
    private JdbcUndoStore store;

    private UiFixtures.Ids ids;

    private final MockHttpSession session = new MockHttpSession();

    @TestConfiguration
    static class Stub {

        @Bean
        StubDesk stubDesk() {
            return new StubDesk();
        }
    }

    static final class StubDesk implements UndoDesk, PageActions {

        volatile UndoPreview.Status status = UndoPreview.Status.READY;
        volatile UndoSubmission answer = UndoSubmission.refused("not set");
        volatile String weaken;
        volatile CountDownLatch entered;
        volatile CountDownLatch gate;
        final List<String> submitted = new CopyOnWriteArrayList<>();

        @Override
        public Optional<UndoPreview> preview(long changeId, UndoRequest request) {
            if (changeId == 999_999) {
                return Optional.empty();
            }
            return Optional.of(preview(changeId, request, status, weaken));
        }

        static UndoPreview preview(long changeId, UndoRequest request, UndoPreview.Status status) {
            return preview(changeId, request, status, null);
        }

        static UndoPreview preview(long changeId, UndoRequest request, UndoPreview.Status status, String weaken) {
            boolean conflict = status == UndoPreview.Status.REFUSED;
            List<UndoPreview.Step> steps = List.of(
                    new UndoPreview.Step(1, "Remove role SALES_MANAGER from the realm scope mapping of client scope 'roles'",
                            UiFixtures.INCIDENT_SENTENCE, null, "Now in Keycloak: as change " + changeId + " left it.",
                            "pending", "manage-clients, manage-realm", null, null, List.of()),
                    new UndoPreview.Step(2, "Delete realm role " + UiFixtures.HOSTILE + ", which change " + changeId
                            + " created", "Realm role was created", "Deleting a role also takes it away from every user.",
                            conflict ? "Now in Keycloak: different from what change " + changeId + " left."
                                    : "Now in Keycloak: as change " + changeId + " left it.", conflict ? "conflict" : "pending",
                            "manage-realm", "SALES_MANAGER", "Type SALES_MANAGER to delete realm role SALES_MANAGER",
                            List.of()));
            return new UndoPreview(changeId, status, conflict ? "Canarealm cannot undo change " + changeId + " now." : null,
                    conflict ? "For 1 of 2 steps, Keycloak no longer has what change " + changeId + " left behind."
                            : "Keycloak still has what change " + changeId + " left behind.",
                    Instant.parse("2026-12-24T10:30:12Z"), "shop", "http://localhost:8180", steps,
                    List.of(new UndoPreview.Manual("Identity provider 'x': secret changed", "the value before is a secret.",
                            "Set it in the admin console.")),
                    "The realm should be as in snapshot 1.",
                    status == UndoPreview.Status.NEEDS_WRITER ? null
                            : new UndoPreview.Writer("canarealm-writer", "master", "realm shop at http://localhost:8180"),
                    "manage-clients, manage-realm", "Canarealm's reader can only read.", 1, request.skipDeletions(),
                    weaken == null ? null : "shop", weaken, DIGEST, request, true);
        }

        @Override
        public UndoSubmission submit(long changeId, UndoRequest request, String planDigest, Map<String, String> typed,
                String requestedBy) {
            submitted.add(changeId + " " + planDigest + " " + typed + " " + requestedBy);
            if (entered != null) {
                entered.countDown();
                try {
                    gate.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return answer;
        }

        @Override
        public Optional<PageAction> forChange(long changeId) {
            return Optional.of(new PageAction("Undo this change", "Canarealm can put back what this change did in Keycloak.",
                    "Undo…", "/changes/" + changeId + "/undo", null, null));
        }

        @Override
        public Optional<PageAction> forProblem(long problemId) {
            return Optional.of(new PageAction("Undo", "If not, undo it. Canarealm shows the steps first.", "Undo…",
                    "/changes/1/undo?problem=" + problemId, null, null));
        }
    }

    @BeforeEach
    void seed() {
        ids = UiFixtures.incident(jdbc, target.url().toString(), target.realm());
        desk.status = UndoPreview.Status.READY;
        desk.weaken = null;
        desk.entered = null;
        desk.gate = null;
        desk.submitted.clear();
    }

    private String html(MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse response = mvc.perform(request.with(ADMIN).session(session)).andExpect(status().isOk())
                .andReturn().getResponse();
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private String once(String page) {
        Matcher matcher = ONCE.matcher(page);
        assertThat(matcher.find()).as("the page has a single-use token").isTrue();
        return matcher.group(1);
    }

    private MockHttpServletRequestBuilder submit(String once) {
        return post("/changes/" + ids.change() + "/undo").param("once", once).param("plan", DIGEST)
                .param("confirm-2", "SALES_MANAGER").with(ADMIN).with(csrf()).session(session);
    }

    @Test
    void theChangeAndProblemPagesOfferUndoAndTheSidebarLinksTheHistory() throws Exception {
        String change = html(get("/changes/" + ids.change()));
        assertThat(change).contains("Undo this change").contains("href=\"/changes/" + ids.change() + "/undo\"")
                .contains("Canarealm can put back what this change did in Keycloak.")
                .contains("<a href=\"/undo\"").contains("Undo history");
        String problem = html(get("/problems/" + ids.danger()));
        assertThat(problem).contains("If not, undo it. Canarealm shows the steps first.")
                .contains("href=\"/changes/1/undo?problem=" + ids.danger() + "\"").contains("Accept…");
    }

    @Test
    void thePreviewShowsThePlanTheWriterTheManualItemsAndAConfirmDialogWithATypedField() throws Exception {
        String page = html(get("/changes/" + ids.change() + "/undo").param("problem", String.valueOf(ids.danger())));

        assertThat(page).contains("<h1>Undo change " + ids.change() + "</h1>")
                .contains("Preview: nothing has changed in Keycloak yet.")
                .contains("Remove role SALES_MANAGER from the realm scope mapping of client scope &#39;roles&#39;")
                .contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;").doesNotContain("<script>alert")
                .contains("Not undoable here").contains("Do it by hand: Set it in the admin console.")
                .contains("<code>canarealm-writer</code>").contains("Rights needed")
                .contains("<dialog id=\"undo-dialog\"").contains("data-dialog=\"undo-dialog\"")
                .contains("name=\"confirm-2\"").contains("autocomplete=\"off\"").contains("spellcheck=\"false\"")
                .contains("Type SALES_MANAGER to delete realm role SALES_MANAGER")
                .contains("name=\"plan\" value=\"" + DIGEST + "\"")
                .contains("name=\"problem\" value=\"" + ids.danger() + "\"").contains("name=\"_csrf\"")
                .contains("href=\"/changes/" + ids.change() + "/undo/confirm?problem=" + ids.danger() + "\"")
                .contains("Leave out the deletions")
                .contains("<a href=\"/problems/" + ids.danger() + "\">Problem " + ids.danger() + "</a>");
        assertThat(once(page)).hasSize(32);
        String confirm = html(get("/changes/" + ids.change() + "/undo/confirm"));
        assertThat(confirm).contains("Confirm the undo of change " + ids.change()).contains("class=\"card form-card\"")
                .contains("id=\"confirm-2\"").doesNotContain("<dialog");
    }

    @Test
    void aRefusedPlanShowsTheConflictAndNoConfirmation() throws Exception {
        desk.status = UndoPreview.Status.REFUSED;

        String page = html(get("/changes/" + ids.change() + "/undo"));

        assertThat(page).contains("Canarealm cannot undo change " + ids.change() + " now.")
                .contains("<strong class=\"badge badge-danger\">Conflict</strong>").contains("Check again")
                .doesNotContain("<dialog").doesNotContain("name=\"once\"").doesNotContain("Ready to undo");
        mvc.perform(get("/changes/" + ids.change() + "/undo/confirm").with(ADMIN).session(session))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/changes/" + ids.change() + "/undo"));
    }

    @Test
    void withoutAWriterThePreviewExplainsWhatIsNeeded() throws Exception {
        desk.status = UndoPreview.Status.NEEDS_WRITER;

        String page = html(get("/changes/" + ids.change() + "/undo"));

        assertThat(page).contains("Canarealm&#39;s reader can only read.").contains("What an undo would do")
                .doesNotContain("<dialog").doesNotContain("Writer account</h2>");
    }

    @Test
    void anUndoNeedsTheCsrfTokenAndAFreshSingleUseConfirmation() throws Exception {
        String page = html(get("/changes/" + ids.change() + "/undo"));
        String once = once(page);

        mvc.perform(post("/changes/" + ids.change() + "/undo").param("once", once).param("plan", DIGEST).with(ADMIN)
                .session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/changes/" + ids.change() + "/undo").param("once", "0".repeat(32)).param("plan", DIGEST)
                        .with(ADMIN).with(csrf()).session(session))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/changes/" + ids.change() + "/undo"));
        mvc.perform(post("/changes/" + ids.change() + "/undo").param("once", once).param("plan", "e".repeat(64))
                        .with(ADMIN).with(csrf()).session(session))
                .andExpect(redirectedUrl("/changes/" + ids.change() + "/undo"));
        assertThat(desk.submitted).isEmpty();

        String again = once(html(get("/changes/" + ids.change() + "/undo")));
        desk.answer = UndoSubmission.started(41);
        mvc.perform(submit(again)).andExpect(status().isFound()).andExpect(redirectedUrl("/undo/41"));
        assertThat(desk.submitted).singleElement().asString().contains(DIGEST).contains("confirm-2=SALES_MANAGER")
                .endsWith("admin (administrator password)");
        mvc.perform(submit(again)).andExpect(status().isFound()).andExpect(redirectedUrl("/undo/41"));
        assertThat(desk.submitted).hasSize(1);
    }

    @Test
    void aWrongTypedNameShowsTheConfirmPageAgainWithTheErrorAndChangesNothing() throws Exception {
        String once = once(html(get("/changes/" + ids.change() + "/undo")));
        desk.answer = UndoSubmission.invalid(Map.of("confirm-2", "Type SALES_MANAGER exactly as shown to confirm step 2."
                + " Nothing was changed."), StubDesk.preview(ids.change(), new UndoRequest(null, false),
                UndoPreview.Status.READY));

        MockHttpServletResponse response = mvc.perform(submit(once).param("confirm-2", "sales_manager"))
                .andExpect(status().isBadRequest()).andReturn().getResponse();

        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("Type SALES_MANAGER exactly as shown to confirm step 2. Nothing was changed.")
                .contains("role=\"alert\"").contains("aria-invalid=\"true\"").contains("autofocus")
                .contains("name=\"once\"");
    }

    @Test
    void aRefusalAtTheLastMomentGoesBackToThePreviewWithItsReason() throws Exception {
        String once = once(html(get("/changes/" + ids.change() + "/undo")));
        desk.answer = UndoSubmission.refused("Not run: undo 4 of realm shop is still running. Nothing was changed.");

        mvc.perform(submit(once)).andExpect(status().isFound())
                .andExpect(redirectedUrl("/changes/" + ids.change() + "/undo"))
                .andExpect(flash().attribute("message", "Not run: undo 4 of realm shop is still running. Nothing was"
                        + " changed."))
                .andExpect(flash().attribute("messageStyle", "warning"));
        assertThat(html(get("/changes/" + ids.change() + "/undo").flashAttr("message", "Not run: x.")
                .flashAttr("messageStyle", "warning"))).contains("class=\"message message-warning\" role=\"status\"");
    }

    @Test
    void theResultAndTheHistoryShowEveryStepWithoutSecrets() throws Exception {
        long run = store.start(new UndoRows.NewRun(ids.realm(), ids.change(), ids.danger(), "admin (administrator password)",
                "master", "canarealm-writer", DIGEST, "{}", Instant.parse("2026-12-24T10:31:02Z"), List.of(
                        new UndoRows.NewStep(1, "scope-mapping-remove", "Remove role SALES_MANAGER from the realm scope"
                                + " mapping of client scope 'roles'", "1", "planned"),
                        new UndoRows.NewStep(2, "delete-realm-role", "Delete realm role SALES_MANAGER", "2", "planned"))))
                .orElseThrow();
        store.step(run, 1, "done", 204, null, Instant.parse("2026-12-24T10:31:03Z"));
        store.step(run, 2, "failed", 403, "Keycloak refused it (403 Forbidden): the writer account lacks a right this step"
                + " needs (manage-realm).", Instant.parse("2026-12-24T10:31:03Z"));
        store.finish(run, UndoRows.STOPPED, Instant.parse("2026-12-24T10:31:04Z"), null, null, null, null,
                "The check after the undo failed: x.", null);

        String result = html(get("/undo/" + run));
        assertThat(result).contains("<h1>Undo " + run + "</h1>").contains("Stopped at step 2 of 2.")
                .contains("Written at 10:31:03 UTC and checked").contains("Keycloak refused it (403 Forbidden)")
                .contains("The check after the undo failed: x.").contains("canarealm-writer")
                .contains("href=\"/changes/" + ids.change() + "\"");
        String history = html(get("/undo"));
        assertThat(history).contains("Undo history").contains("href=\"/undo/" + run + "\"")
                .contains("1 of 2 steps written, 1 failed").contains("badge-warning");
        assertThat(html(get("/changes/" + ids.change()))).contains("Undo history of change " + ids.change());
        mvc.perform(get("/undo/999999").with(ADMIN)).andExpect(status().isNotFound());
        mvc.perform(get("/changes/999999/undo").with(ADMIN)).andExpect(status().isNotFound());
    }

    @Test
    void aStepWhoseWriteIsUnknownIsNeverReportedAsNothingChanged() throws Exception {
        long run = store.start(new UndoRows.NewRun(ids.realm(), ids.change(), null, "admin (administrator password)",
                "master", "canarealm-writer", DIGEST, "{}", Instant.parse("2026-12-24T10:31:02Z"), List.of(
                        new UndoRows.NewStep(1, "scope-mapping-remove", "Remove role SALES_MANAGER from the realm scope"
                                + " mapping of client scope 'roles'", "1", "planned"),
                        new UndoRows.NewStep(2, "delete-realm-role", "Delete realm role SALES_MANAGER", "2", "planned"))))
                .orElseThrow();
        store.step(run, 1, "unknown", null, "Keycloak did not answer in time. Canarealm does not know whether this step"
                + " was written; the next check shows it.", Instant.parse("2026-12-24T10:31:33Z"));
        store.step(run, 2, "not-run", null, null, null);
        store.finish(run, UndoRows.STOPPED, Instant.parse("2026-12-24T10:31:34Z"), null, null, null, null, null, null);

        String result = html(get("/undo/" + run));

        assertThat(result).contains("Stopped at step 1 of 2: Canarealm does not know whether this step was written.")
                .contains("Look at the realm before you start Undo… again.").doesNotContain("Nothing was changed");
        assertThat(html(get("/undo"))).contains("0 of 2 steps written, 1 unknown");
    }

    @Test
    void aWrittenUndoWhoseCheckDidNotRunIsNotReportedAsDone() throws Exception {
        long run = store.start(new UndoRows.NewRun(ids.realm(), ids.change(), null, "admin (administrator password)",
                "master", "canarealm-writer", DIGEST, "{\"notExact\":[\"1 item is not undoable here\"]}",
                Instant.parse("2026-12-24T10:31:02Z"), List.of(new UndoRows.NewStep(1, "scope-mapping-remove",
                        "Remove role SALES_MANAGER", "1", "planned")))).orElseThrow();
        store.step(run, 1, "unchecked", 204, null, Instant.parse("2026-12-24T10:31:03Z"));
        store.finish(run, UndoRows.DONE, Instant.parse("2026-12-24T10:31:04Z"), null, null, null, null,
                "The check after the undo failed: Keycloak was not reachable. The next scheduled check records the"
                        + " result.", null);

        String result = html(get("/undo/" + run));

        assertThat(result).contains("banner-warning").contains("Written, not checked yet")
                .doesNotContain("Keycloak has the settings from before change");
    }

    @Test
    void aSecondSubmitWhileTheFirstIsStillRunningSaysSoAndRunsNothing() throws Exception {
        String once = once(html(get("/changes/" + ids.change() + "/undo")));
        desk.answer = UndoSubmission.started(41);
        desk.entered = new CountDownLatch(1);
        desk.gate = new CountDownLatch(1);

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> {
            try {
                return mvc.perform(submit(once)).andReturn().getResponse().getRedirectedUrl();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(desk.entered.await(10, TimeUnit.SECONDS)).isTrue();
        mvc.perform(submit(once)).andExpect(status().isFound()).andExpect(redirectedUrl("/undo"))
                .andExpect(flash().attribute("message", "This undo was already sent and is still running. Its result is"
                        + " in the Undo history."));
        desk.gate.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("/undo/41");
        assertThat(html(get("/undo").flashAttr("message", "This undo was already sent and is still running.")))
                .contains("This undo was already sent and is still running.");
        assertThat(desk.submitted).hasSize(1);
        mvc.perform(submit(once)).andExpect(redirectedUrl("/undo/41"))
                .andExpect(flash().attribute("message", "This undo was already sent. Here is its result."));
    }

    @Test
    void theDialogClosesOnlyThroughItsButtonsSoEnterSubmitsTheTypedName() throws Exception {
        String page = html(get("/changes/" + ids.change() + "/undo"));

        assertThat(page).doesNotContain("formmethod=\"dialog\"").contains("type=\"button\" data-close");
        String dialog = page.substring(page.indexOf("<dialog id=\"undo-dialog\""));
        assertThat(dialog.indexOf("type=\"submit\"")).isGreaterThan(dialog.indexOf("name=\"confirm-2\""));
    }

    @Test
    void aWeakeningIsShownOnThePreviewItselfAndAsksForTheRealmName() throws Exception {
        desk.weaken = "This undo makes realm shop less safe: it brings back a new DANGER problem (Require SSL is none).";

        String page = html(get("/changes/" + ids.change() + "/undo"));

        String preview = page.substring(0, page.indexOf("<dialog"));
        assertThat(preview).contains("<p class=\"banner banner-danger\">This undo makes realm shop less safe");
        assertThat(page).contains("name=\"confirm-realm\"").contains("You type a name to confirm.");
    }
}
