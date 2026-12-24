// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.core.config.KeycloakTarget;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "canarealm.keycloak.url=https://sso.example.com",
        "canarealm.keycloak.realm=customers",
        "canarealm.keycloak.reader.client-secret=reader-secret-without-canary",
        "spring.datasource.url=jdbc:h2:mem:web-without-canary-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class WithoutCanaryClientIT {

    private static final Pattern CANARY_SECRET_ROW = Pattern.compile(
            "<th scope=\"row\">Canary secret</th>\\s*<td>\\s*<span class=\"value\">([^<]*)</span>");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KeycloakTarget target;

    @Test
    void theSettingsPageSaysThatOnlyTheProTokenCanaryNeedsTheCanarySecret() throws Exception {
        String page = html("/settings");

        Matcher row = CANARY_SECRET_ROW.matcher(page);
        assertThat(row.find()).isTrue();
        assertThat(row.group(1)).isEqualTo("Not set (only needed for the Pro token canary)");
        assertThat(page).contains("canarealm.keycloak.canary.client-secret").contains("CANAREALM_KEYCLOAK_CANARY_CLIENTSECRET")
                .contains("Set (hidden)").doesNotContain("reader-secret-without-canary");
        assertThat(target.canary().hasSecret()).isFalse();
    }

    @Test
    void theDashboardAndTheCanaryPageWorkWithoutTheCanaryClient() throws Exception {
        assertThat(html("/")).contains("Token canary").contains("Not in this build");
        assertThat(html("/canary")).contains("This build of Canarealm has no Pro module, so the canary is not part of it.");
    }

    private String html(String path) throws Exception {
        return mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
