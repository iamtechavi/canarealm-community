// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "canarealm.keycloak.url=https://sso.example.com",
        "canarealm.keycloak.realm=customers",
        "canarealm.keycloak.reader.client-secret=reader-secret",
        "spring.datasource.url=jdbc:h2:mem:web-generated-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class GeneratedPasswordIT {

    private static final Pattern GENERATED = Pattern.compile("Using generated administrator password: (\\S+)");

    @Autowired
    private MockMvc mvc;

    @Test
    void withoutAConfiguredPasswordARandomOneIsLoggedOnceAndWorks(CapturedOutput output) throws Exception {
        Matcher matcher = GENERATED.matcher(output.getAll());
        assertThat(matcher.find()).isTrue();
        String password = matcher.group(1);
        assertThat(matcher.find()).isFalse();
        assertThat(password).hasSize(24).matches("[A-Za-z2-9]+");
        assertThat(output.getAll()).contains("Canarealm made this password for the user 'admin' because"
                + " canarealm.ui.admin.password is not set");

        mvc.perform(post("/login").param("username", "admin").param("password", password).with(csrf()))
                .andExpect(redirectedUrl("/"));
        mvc.perform(post("/login").param("username", "admin").param("password", password + "x").with(csrf()))
                .andExpect(redirectedUrl("/login?error"));
        String login = mvc.perform(get("/login")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(login).contains("No administrator password is configured. A password for this run was written once to"
                + " the Canarealm log at startup.").doesNotContain("With your Keycloak account");
        assertThat(output.getAll()).doesNotContain("Sign-in through Keycloak is on");
        String occurrences = output.getAll().replaceFirst(Pattern.quote(password), "");
        assertThat(occurrences).doesNotContain(password);
    }
}
