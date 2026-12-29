// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.core.config.KeycloakTarget;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "canarealm.keycloak.realms=partners",
        "spring.datasource.url=jdbc:h2:mem:one-realm-edition-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OneRealmEditionIT {

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KeycloakTarget target;

    private UiFixtures.Ids partners;

    @BeforeEach
    void seed() {
        UiFixtures.incident(jdbc, target.url().toString(), "shop");
        partners = UiFixtures.incident(jdbc, target.url().toString(), "partners", false);
    }

    @Test
    void oneRealmIsWatchedWithoutASwitcherOrRedirectsAndTheNoteIsHonest() throws Exception {
        String dashboard = html(get("/"));

        assertThat(dashboard).doesNotContain("data-realm-switch").doesNotContain("href=\"/realms\"")
                .contains("Canarealm watches one realm: shop.")
                .contains("1 more realm is configured (partners), but this build has no Pro module, so it watches one"
                        + " realm. Canarealm does not check it; what it stored earlier stays readable.")
                .contains("Action needed: 2 DANGER problems are open.")
                .contains("href=\"/problems\"");
        mvc.perform(get("/realms").with(ADMIN)).andExpect(redirectedUrl("/"));

        String settings = html(get("/settings"));
        assertThat(settings).contains("This build watches one realm. Watching every realm of a Keycloak server comes"
                + " with the official Canarealm image and a Canarealm Pro license (docs/realms.md).")
                .contains("No: needs Canarealm Pro")
                .contains("partners (not watched: not in this build)");
    }

    @Test
    void theDashboardUpdateHasNoAllRealmsCount() throws Exception {
        String update = html(get("/dashboard/cards"));

        assertThat(update).contains("id=\"nav-count\"").doesNotContain("nav-count-all");
    }

    @Test
    void theStoredHistoryOfAnotherRealmStaysReadable() throws Exception {
        String list = html(get("/problems").param("realm", "partners").param("state", "all"));
        assertThat(list).contains("href=\"/problems/" + partners.danger() + "\"")
                .contains("Realm partners is not watched now: this build has no Pro module, so it watches one realm.");

        String dashboard = html(get("/").param("realm", "partners"));
        assertThat(dashboard).contains("Not checked now").contains("Canarealm does not check this realm now; this is its"
                + " stored history.").doesNotContain("Next check").doesNotContain("hx-get=\"/dashboard/cards")
                .doesNotContain("Turn automatic updates on");

        String detail = html(get("/problems/" + partners.danger()));
        assertThat(detail).contains("<dt>Realm</dt><dd><span>partners</span>")
                .contains("Realm partners is not watched now");
        mvc.perform(get("/problems").param("realm", "nope").with(ADMIN)).andExpect(status().isNotFound());
    }

    private String html(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(ADMIN)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
