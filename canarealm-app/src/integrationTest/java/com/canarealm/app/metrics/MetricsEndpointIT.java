// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.canarealm.app.web.security.MetricsSecurityConfiguration;
import com.canarealm.app.web.security.WebSecurityConfiguration;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "canarealm.metrics.enabled=true",
        "canarealm.metrics.token=" + MetricsEndpointIT.TOKEN,
        "spring.datasource.url=jdbc:h2:mem:metrics-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MetricsEndpointIT {

    static final String TOKEN = "metrics-it-token-Wq3-7tY_pL0zR9aB2cD4eF6gH8kM1nP5sT";

    private static final Set<String> FREE_FAMILIES = Set.of("canarealm_checks_total", "canarealm_check_duration_seconds",
            "canarealm_check_duration_seconds_max", "canarealm_check_last_success_timestamp_seconds",
            "canarealm_problems_open", "canarealm_changes_total", "canarealm_alerts_sent_total",
            "canarealm_alerts_failed_total", "canarealm_alerts_pending", "canarealm_snapshot_size_bytes");

    private static final Set<String> ALLOWED_LABELS = Set.of("realm", "severity", "channel", "outcome", "le");

    private static final Pattern SAMPLE = Pattern.compile("^(canarealm_[a-z_]+)(?:\\{([^}]*)})? (\\S+)$",
            Pattern.MULTILINE);

    private static final Pattern ANY_SAMPLE = Pattern.compile("^([a-zA-Z_:][a-zA-Z0-9_:]*)\\{(.*)} \\S+$",
            Pattern.MULTILINE);

    private static final Pattern LABEL = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"((?:[^\"\\\\]|\\\\.)*)\"");

    private static boolean seeded;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private CheckMetrics checks;

    @Autowired
    private RestClient.Builder restClients;

    @BeforeEach
    void seed() {
        if (seeded) {
            return;
        }
        seeded = true;
        OffsetDateTime at = OffsetDateTime.ofInstant(Instant.parse("2026-12-30T10:00:00Z"), ZoneOffset.UTC);
        jdbc.sql("INSERT INTO realm (server_url, name, created_at) VALUES (:url, 'shop', :at)")
                .param("url", target.url().toString()).param("at", at).update();
        long realm = jdbc.sql("SELECT id FROM realm WHERE name = 'shop'").query(Long.class).single();
        jdbc.sql("INSERT INTO snapshot (realm_id, captured_at, hash, content) VALUES (:realm, :at, 'h1', '{}')")
                .param("realm", realm).param("at", at).update();
        jdbc.sql("INSERT INTO snapshot (realm_id, captured_at, hash, content) VALUES (:realm, :at, 'h2', :content)")
                .param("realm", realm).param("at", at).param("content", "{\"realm\":\"" + "x".repeat(100) + "\"}").update();
        long first = jdbc.sql("SELECT MIN(id) FROM snapshot").query(Long.class).single();
        long second = jdbc.sql("SELECT MAX(id) FROM snapshot").query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO change (realm_id, previous_snapshot_id, new_snapshot_id, detected_at)
                        VALUES (:realm, :first, :second, :at)""")
                .param("realm", realm).param("first", first).param("second", second).param("at", at).update();
        long change = jdbc.sql("SELECT MAX(id) FROM change").query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO check_run (realm_id, started_at, finished_at, outcome, snapshot_id)
                        VALUES (:realm, :at, :at, 'changed', :snapshot)""")
                .param("realm", realm).param("at", at).param("snapshot", second).update();
        for (String severity : new String[] {"danger", "danger", "warning"}) {
            jdbc.sql("""
                            INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                                resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_at)
                            VALUES (:realm, 'scope-mapping', :subject, :severity, 't', 'e', 'f', '{}', 'open', 1, :change,
                                :snapshot, :at)""")
                    .param("realm", realm).param("subject", "s" + Math.random()).param("severity", severity)
                    .param("change", change).param("snapshot", second).param("at", at).update();
        }
        long problem = jdbc.sql("SELECT MIN(id) FROM problem").query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO notification (problem_id, kind, channel, status, attempts, next_attempt_at, sent_at,
                            subject, body, created_at)
                        VALUES (:problem, 'opened', 'mail', 'sent', 1, :at, :at, 'secops@lab.local subject', 'b', :at)""")
                .param("problem", problem).param("at", at).update();
        jdbc.sql("""
                        INSERT INTO notification (problem_id, kind, channel, status, attempts, next_attempt_at,
                            subject, body, created_at)
                        VALUES (:problem, 'resolved', 'mail', 'failed', 10, :at, 's', 'b', :at)""")
                .param("problem", problem).param("at", at).update();
        checks.checked("shop", new CheckResult(CheckOutcome.CHANGED, 1L, Instant.parse("2026-12-30T10:00:00Z"),
                Instant.parse("2026-12-30T10:00:03Z"), second, first, change, "h2", null, null));
    }

    private String scrape() throws Exception {
        return mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void withoutTheRightBearerTokenTheEndpointRefuses() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"canarealm\""));
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer wrong-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"canarealm\", error=\"invalid_token\""));
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Basic " + Base64.getEncoder()
                .encodeToString(("prometheus:" + TOKEN).getBytes()))).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").param("token", TOKEN).param("access_token", TOKEN))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer " + TOKEN)
                .header("Authorization", "Bearer " + TOKEN)).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").with(user("admin").roles("ADMIN"))).andExpect(status().isUnauthorized());
        String body = mvc.perform(get("/actuator/prometheus")).andReturn().getResponse().getContentAsString();
        assertThat(body).isEmpty();
    }

    @Test
    void theRightTokenGetsTheTextFormatWithStrictHeaders() throws Exception {
        mvc.perform(get("/actuator/prometheus").header("Authorization", "bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/plain")))
                .andExpect(header().string("Content-Security-Policy", MetricsSecurityConfiguration.CONTENT_SECURITY_POLICY))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void theOtherPagesKeepTheirSignInAndPolicy() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env").header("Authorization", "Bearer " + TOKEN)).andExpect(status().isFound());
        mvc.perform(get("/actuator/metrics").header("Authorization", "Bearer " + TOKEN)).andExpect(status().isFound());
        mvc.perform(get("/").header("Authorization", "Bearer " + TOKEN)).andExpect(status().isFound());
        mvc.perform(get("/login")).andExpect(header().string("Content-Security-Policy",
                WebSecurityConfiguration.CONTENT_SECURITY_POLICY));
    }

    @Test
    void theFreeMetricsFollowTheStoredRows() throws Exception {
        String text = scrape();

        assertThat(families(text)).containsAll(FREE_FAMILIES);
        assertThat(text).contains("canarealm_checks_total{outcome=\"changed\",realm=\"shop\"} 1.0")
                .contains("canarealm_checks_total{outcome=\"unchanged\",realm=\"shop\"} 0.0")
                .contains("canarealm_problems_open{realm=\"shop\",severity=\"danger\"} 2.0")
                .contains("canarealm_problems_open{realm=\"shop\",severity=\"warning\"} 1.0")
                .contains("canarealm_changes_total{realm=\"shop\"} 1.0")
                .contains("canarealm_alerts_sent_total{channel=\"mail\"} 1.0")
                .contains("canarealm_alerts_failed_total{channel=\"mail\"} 1.0")
                .contains("canarealm_alerts_pending{channel=\"mail\"} 0.0")
                .contains("canarealm_check_last_success_timestamp_seconds{realm=\"shop\"} 1.7986248E9")
                .contains("canarealm_snapshot_size_bytes{realm=\"shop\"} 112.0")
                .contains("canarealm_check_duration_seconds_bucket{realm=\"shop\",le=\"5.0\"} 1");
        assertThat(text).contains("jvm_memory_used_bytes").contains("process_uptime_seconds");
        assertThat(text).doesNotContain("canarealm_canary").doesNotContain("canarealm_license")
                .doesNotContain("canarealm_undo").doesNotContain("canarealm_realm_access");
    }

    @Test
    void labelsAreFromTheAllowedListAndNoSecretIsInTheScrape() throws Exception {
        String text = scrape();

        Matcher sample = SAMPLE.matcher(text);
        Set<String> labels = new TreeSet<>();
        while (sample.find()) {
            if (sample.group(2) != null) {
                for (String pair : sample.group(2).split(",")) {
                    labels.add(pair.substring(0, pair.indexOf('=')));
                }
            }
        }
        assertThat(labels).isNotEmpty().isSubsetOf(ALLOWED_LABELS);
        assertThat(text).doesNotContain(TOKEN).doesNotContain(target.reader().clientSecret())
                .doesNotContain(target.canary().clientSecret()).doesNotContain("canarealm-admin-lab-password")
                .doesNotContain("@lab.local").doesNotContain("localhost:8180").doesNotContain("disk_free_bytes")
                .doesNotContain("path=\"").doesNotContain(System.getProperty("user.dir"));
        for (String line : text.lines().filter(line -> !line.startsWith("#")).toList()) {
            assertThat(line).doesNotContain("?").doesNotContain("@");
        }
    }

    @Test
    void anOutgoingCallIsMeasuredWithoutTheHostItWentTo() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/realms/shop");
            restClients.build().get().uri(uri).retrieve().toBodilessEntity();
        } finally {
            server.stop(0);
        }

        String text = scrape();

        assertThat(text).contains("http_client_requests_seconds_count{");
        Set<String> hosts = new TreeSet<>(Set.of("127.0.0.1", "localhost"));
        hosts.add(target.url().getHost());
        Matcher sample = ANY_SAMPLE.matcher(text);
        int samples = 0;
        while (sample.find()) {
            samples++;
            Matcher label = LABEL.matcher(sample.group(2));
            while (label.find()) {
                assertThat(label.group(1)).as(sample.group()).isNotEqualTo("client_name");
                for (String host : hosts) {
                    assertThat(label.group(2)).as(sample.group()).doesNotContain(host);
                }
            }
        }
        assertThat(samples).isGreaterThan(20);
    }

    private static Set<String> families(String text) {
        Set<String> names = new TreeSet<>();
        Matcher sample = SAMPLE.matcher(text);
        while (sample.find()) {
            String name = sample.group(1);
            names.add(name.endsWith("_bucket") || name.endsWith("_count") || name.endsWith("_sum")
                    ? name.substring(0, name.lastIndexOf('_')) : name);
        }
        return names;
    }
}
