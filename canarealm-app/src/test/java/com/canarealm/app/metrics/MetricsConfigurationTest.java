// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(OutputCaptureExtension.class)
class MetricsConfigurationTest {

    private static final String TOKEN = "prometheus-token-for-the-configuration-test-0123";

    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", "reader-secret-for-metrics-test"),
            new ClientCredentials("canarealm-canary", ""), Duration.ofMinutes(5), "master", List.of());

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MetricsProperties.class)
    static class Properties {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, MetricsConfiguration.class)
            .withBean(KeycloakTarget.class, () -> TARGET)
            .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
            .withBean(AlertChannels.class, () -> new AlertChannels(Set.of("mail")));

    @Test
    void metricsAreOffByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(MetricsToken.class).doesNotHaveBean(CheckMetrics.class)
                    .doesNotHaveBean(StoredMetrics.class);
        });
    }

    @Test
    void withATokenTheMetricBeansExistAndTheLogNeverShowsTheToken(CapturedOutput output) {
        runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MetricsToken.class).hasSingleBean(CheckMetrics.class)
                    .hasSingleBean(StoredMetrics.class);
            assertThat(context.getBean(MetricsToken.class).matches(TOKEN)).isTrue();
        });
        assertThat(output.getAll()).contains("Prometheus metrics are on at /actuator/prometheus (bearer token required)")
                .doesNotContain(TOKEN);
    }

    @Test
    void aMissingOrBadTokenStopsStartupWithoutPrintingIt() {
        runner.withPropertyValues("canarealm.metrics.enabled=true").run(context -> assertThat(context).getFailure()
                .rootCause().isInstanceOf(InvalidMetricsConfigurationException.class)
                .hasMessageContaining("canarealm.metrics.token must be set"));
        for (String bad : new String[] {"too-short", "a token with spaces in it that is long enough"}) {
            runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + bad).run(context ->
                    assertThat(context).getFailure().rootCause().hasMessageNotContaining(bad)
                            .hasMessageContaining("32 to 512 characters"));
        }
    }

    @Test
    void aSeparateManagementPortIsRefused() {
        runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN,
                "server.port=8190", "management.server.port=9190").run(context -> assertThat(context).getFailure()
                        .rootCause().hasMessageContaining("management.server.port is set"));
        runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN,
                "server.port=8190", "management.server.port=8190").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void aPathMappingThatMovesTheScrapeAwayFromItsProtectionIsRefused() {
        for (String mapping : new String[] {"metrics", "/", "prometheus/raw"}) {
            runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN,
                    "management.endpoints.web.path-mapping.prometheus=" + mapping).run(context -> assertThat(context)
                            .getFailure().rootCause().isInstanceOf(InvalidMetricsConfigurationException.class)
                            .hasMessageContaining("management.endpoints.web.path-mapping.prometheus is set")
                            .hasMessageContaining("/actuator/prometheus only"));
        }
        for (String mapping : new String[] {"prometheus", "/prometheus"}) {
            runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN,
                    "management.endpoints.web.path-mapping.prometheus=" + mapping).run(context -> assertThat(context)
                            .hasNotFailed());
        }
    }

    @Test
    void theHostOfAnOutgoingCallNeverBecomesALabel() {
        runner.withPropertyValues("canarealm.metrics.enabled=true", "canarealm.metrics.token=" + TOKEN).run(context -> {
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            context.getBeanProvider(MeterFilter.class).orderedStream().forEach(registry.config()::meterFilter);
            Timer.builder("http.client.requests").tag("client.name", "10.0.12.7").tag("uri", "none")
                    .tag("outcome", "SUCCESS").register(registry).record(Duration.ofMillis(20));
            Timer.builder("http.client.requests").tag("client.name", "sso.example.com").tag("uri", "none")
                    .tag("outcome", "SUCCESS").register(registry).record(Duration.ofMillis(30));
            LongTaskTimer.builder("http.client.requests.active").tag("client.name", "10.0.12.7").tag("uri", "none")
                    .register(registry);

            assertThat(registry.get("http.client.requests").timer().count()).isEqualTo(2);
            assertThat(registry.get("http.client.requests").timer().getId().getTag("uri")).isEqualTo("none");
            for (Meter meter : registry.getMeters()) {
                assertThat(meter.getId().getTag("client.name")).as(meter.getId().getName()).isNull();
                assertThat(meter.getId().getTags().toString()).doesNotContain("10.0.12.7")
                        .doesNotContain("sso.example.com");
            }
        });
    }

    @Test
    void theFailureReportNamesTheSettingsOnly() {
        FailureAnalysis analysis = new InvalidMetricsConfigurationFailureAnalyzer().analyze(
                new InvalidMetricsConfigurationException("canarealm.metrics.token must be set"));

        assertThat(analysis.getDescription()).isEqualTo("Invalid metrics configuration (canarealm.metrics):"
                + " canarealm.metrics.token must be set");
        assertThat(analysis.getAction()).contains("CANAREALM_METRICS_TOKEN").contains("docs/metrics.md");
    }
}
