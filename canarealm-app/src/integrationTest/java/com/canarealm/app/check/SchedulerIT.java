// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.canarealm.core.config.KeycloakTarget;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "canarealm.keycloak.url=http://127.0.0.1:9",
        "canarealm.keycloak.check-interval=10s",
        "canarealm.scheduler.initial-delay=100ms",
        "spring.datasource.url=jdbc:h2:mem:scheduler-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local")
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class SchedulerIT {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KeycloakTarget target;

    @Test
    void aDeadKeycloakIsRecordedAsAFailedCheckAndTheApplicationStaysHealthy(CapturedOutput output) {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.sql("SELECT COUNT(*) FROM check_run WHERE outcome = 'failed'").query(Long.class).single() > 0);

        Map<String, Object> run = jdbc.sql("SELECT * FROM check_run ORDER BY id LIMIT 1").query().singleRow();
        assertThat(run.get("outcome")).isEqualTo("failed");
        assertThat(run.get("finished_at")).isNotNull();
        assertThat(run.get("snapshot_id")).isNull();
        assertThat((String) run.get("error_message"))
                .startsWith("Keycloak is not reachable at http://127.0.0.1:9 (")
                .doesNotContain(target.reader().clientSecret(), target.canary().clientSecret());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM snapshot").query(Long.class).single()).isZero();

        RestClient http = RestClient.create("http://localhost:" + port);
        for (String path : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
            Map<String, Object> health = http.get().uri(path).retrieve().body(new ParameterizedTypeReference<>() {
            });
            assertThat(health).as(path).containsEntry("status", "UP");
        }
        assertThat(output.getOut()).contains("WARN").containsPattern(
                "Check 1 of realm 'shop': failed, Keycloak is not reachable at http://127.0.0.1:9 \\(.*\\) \\(\\d+ ms\\)");
        assertThat(output.getAll()).doesNotContain(target.reader().clientSecret(), target.canary().clientSecret());
    }
}
