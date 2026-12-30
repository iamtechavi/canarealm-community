// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.app.web.security.WebSecurityConfiguration;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:web-security-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class WebSecurityIT {

    static final String LAB_PASSWORD = "canarealm-admin-lab-password";

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/changes", "/changes/1", "/problems", "/problems/1", "/problems/1/accept", "/canary",
            "/settings", "/licenses", "/actuator/info", "/actuator/env", "/dashboard/cards"})
    void everyPageNeedsASignIn(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/login", "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness",
            "/assets/canarealm.css", "/assets/canarealm.js", "/assets/theme.js", "/assets/favicon.svg",
            "/assets/vendor/htmx-2.0.11/htmx.min.js", "/assets/vendor/htmx-2.0.11/LICENSE.txt",
            "/assets/vendor/geist-1.10.0/Geist-Variable.woff2", "/assets/vendor/geist-1.10.0/GeistMono-Variable.woff2",
            "/assets/vendor/geist-1.10.0/LICENSE.txt", "/assets/vendor/primeicons-7.0.0/primeicons.css",
            "/assets/vendor/primeicons-7.0.0/fonts/primeicons.woff2", "/assets/vendor/primeicons-7.0.0/LICENSE.txt"})
    void onlyTheSignInPageTheAssetsAndHealthAreOpen(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    void thePrometheusEndpointIsOffByDefaultForEveryone() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer any-token-at-all-0123456789abcdef"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/actuator/prometheus").with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
        assertThat(mvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getContentAsString()).isEmpty();
    }

    @Test
    void theVersionedVendorFilesMayBeCachedButCanarealmsOwnFilesAndPagesMayNot() throws Exception {
        for (String path : new String[] {"/assets/vendor/primeicons-7.0.0/primeicons.css",
                "/assets/vendor/htmx-2.0.11/htmx.min.js"}) {
            mvc.perform(get(path)).andExpect(header().string("Cache-Control", "max-age=31536000, public, immutable"));
        }
        for (String path : new String[] {"/assets/vendor/geist-1.10.0/Geist-Variable.woff2",
                "/assets/vendor/geist-1.10.0/GeistMono-Variable.woff2",
                "/assets/vendor/primeicons-7.0.0/fonts/primeicons.woff2"}) {
            mvc.perform(get(path))
                    .andExpect(header().string("Cache-Control", "max-age=31536000, public, immutable"))
                    .andExpect(header().string("Content-Type", "font/woff2"));
        }
        for (String path : new String[] {"/assets/vendor/htmx-2.0.11/LICENSE.txt", "/assets/vendor/geist-1.10.0/LICENSE.txt",
                "/assets/vendor/primeicons-7.0.0/LICENSE.txt"}) {
            mvc.perform(get(path)).andExpect(header().string("Content-Type", containsString("text/plain")));
        }
        for (String path : new String[] {"/assets/canarealm.css", "/assets/canarealm.js", "/assets/theme.js"}) {
            mvc.perform(get(path)).andExpect(header().string("Cache-Control", containsString("no-store")));
        }
        mvc.perform(get("/assets/theme.js")).andExpect(header().string("Content-Type", containsString("javascript")));
        mvc.perform(get("/login")).andExpect(header().string("Cache-Control", containsString("no-store")));
        mvc.perform(get("/assets/vendor/pico-2.1.1/pico.min.css")).andExpect(status().isNotFound());
    }

    @Test
    void anHtmxRequestWithoutASessionGets401AndARedirectHeaderInsteadOfTheSignInPage() throws Exception {
        MvcResult result = mvc.perform(get("/dashboard/cards").header("HX-Request", "true"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("HX-Redirect", "/login?expired"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("Sign in");
    }

    @Test
    void everyAnswerCarriesAStrictContentSecurityPolicyAndTheSecurityHeaders() throws Exception {
        for (String path : new String[] {"/login", "/assets/canarealm.css", "/assets/theme.js"}) {
            mvc.perform(get(path))
                    .andExpect(header().string("Content-Security-Policy", "default-src 'none'; script-src 'self';"
                            + " style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; form-action"
                            + " 'self'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Referrer-Policy", "same-origin"))
                    .andExpect(header().string("Permissions-Policy", WebSecurityConfiguration.PERMISSIONS_POLICY))
                    .andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin"));
        }
        mvc.perform(get("/").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate"));
    }

    @Test
    void theAdministratorPasswordSignsInAndAWrongOneDoesNot() throws Exception {
        mvc.perform(login("admin", LAB_PASSWORD))
                .andExpect(status().isFound()).andExpect(redirectedUrl("/"));
        mvc.perform(login("ADMIN", LAB_PASSWORD))
                .andExpect(redirectedUrl("/"));
        mvc.perform(login("admin", "wrong-password").with(from("192.0.2.10")))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(login("nobody", LAB_PASSWORD).with(from("192.0.2.10")))
                .andExpect(redirectedUrl("/login?error"));
        String page = mvc.perform(get("/login").param("error", "")).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("The username or password is wrong.").contains("role=\"alert\"")
                .contains("Sign in to Canarealm").doesNotContain("realm shop").doesNotContain("localhost:8180");
    }

    @Test
    void afterSigningInTheBrowserReturnsToThePageItAskedFor() throws Exception {
        MvcResult asked = mvc.perform(get("/problems/7")).andExpect(redirectedUrl("/login")).andReturn();
        HttpSession session = asked.getRequest().getSession(false);

        mvc.perform(login("admin", LAB_PASSWORD).with(session((MockHttpSession) session)))
                .andExpect(redirectedUrl("http://localhost/problems/7?continue"));
    }

    @Test
    void anHtmxRequestIsNeverRememberedAsThePageToReturnTo() throws Exception {
        MvcResult asked = mvc.perform(get("/dashboard/cards").header("HX-Request", "true")).andReturn();
        HttpSession session = asked.getRequest().getSession(false);
        MockHttpSession mock = session == null ? new MockHttpSession() : (MockHttpSession) session;

        mvc.perform(login("admin", LAB_PASSWORD).with(session(mock)))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void formsWithoutAValidCsrfTokenAreRefused() throws Exception {
        mvc.perform(post("/problems/1/accept").param("reason", "intended").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/problems/1/accept").param("reason", "intended").with(user("admin").roles("ADMIN"))
                .with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post("/login").param("username", "admin").param("password", LAB_PASSWORD))
                .andExpect(status().isForbidden());
        mvc.perform(post("/logout").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void aFormFromASessionThatAlreadyEndedLeadsToTheSignInPage() throws Exception {
        mvc.perform(post("/logout").param("_csrf", "token-of-the-old-session").with(endedSession()))
                .andExpect(redirectedUrl("/login?logout"));
        mvc.perform(post("/problems/1/accept").param("reason", "intended").param("_csrf", "old").with(endedSession()))
                .andExpect(redirectedUrl("/login?expired"));
        mvc.perform(post("/login").param("username", "admin").param("password", LAB_PASSWORD).param("_csrf", "old")
                        .with(endedSession()))
                .andExpect(redirectedUrl("/login?expired"));
        mvc.perform(post("/problems/1/accept").param("reason", "intended").with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
    }

    @Test
    void signingOutEndsTheSessionAndDeletesTheCookie() throws Exception {
        mvc.perform(post("/logout").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/login?logout"))
                .andExpect(header().string("Set-Cookie", containsString("CANAREALM_SESSION=;")));
        String page = mvc.perform(get("/login").param("logout", "")).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("You are signed out.");
    }

    @Test
    void repeatedWrongPasswordsLockTheSignInForThatAddressEvenWithTheRightPassword() throws Exception {
        for (int attempt = 1; attempt < 5; attempt++) {
            mvc.perform(login("admin", "guess-" + attempt).with(from("198.51.100.9")))
                    .andExpect(redirectedUrl("/login?error"));
        }
        MvcResult locked = mvc.perform(login("admin", "guess-5").with(from("198.51.100.9")))
                .andExpect(redirectedUrl("/login?locked")).andReturn();
        mvc.perform(login("admin", LAB_PASSWORD).with(from("198.51.100.9")))
                .andExpect(redirectedUrl("/login?locked"));
        mvc.perform(login("admin", LAB_PASSWORD).with(from("198.51.100.10")))
                .andExpect(redirectedUrl("/"));
        String page = mvc.perform(get("/login").param("locked", "")
                        .session((MockHttpSession) locked.getRequest().getSession()))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("Too many failed sign-ins. Wait 1 minute, then try again.");
    }

    @Test
    void aSignedInAdministratorSeesThePagesAndIsSentAwayFromTheSignInPage() throws Exception {
        mvc.perform(get("/login").with(user("admin").roles("ADMIN"))).andExpect(redirectedUrl("/"));
        String dashboard = mvc.perform(get("/").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(dashboard).contains("<h1>Dashboard</h1>").contains("Signed in as <strong>admin</strong>")
                .contains("name=\"_csrf\"").contains("hx-headers=\"{&quot;X-CSRF-TOKEN&quot;:&quot;")
                .contains("Lab profile 'local' is active");
        mvc.perform(get("/actuator/info").with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/actuator/env").with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
    }

    @Test
    void aUserWithoutTheAdministratorRoleIsRefused() throws Exception {
        mvc.perform(get("/").with(user("someone").roles("VIEWER"))).andExpect(status().isForbidden());
    }

    private static RequestPostProcessor endedSession() {
        return request -> {
            request.setRequestedSessionId("ended-session");
            request.setRequestedSessionIdValid(false);
            return request;
        };
    }

    private static MockHttpServletRequestBuilder login(String username, String password) {
        return post("/login").param("username", username).param("password", password).with(csrf());
    }

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private static RequestPostProcessor session(MockHttpSession session) {
        return request -> {
            ((MockHttpServletRequest) request).setSession(session);
            return request;
        };
    }
}
