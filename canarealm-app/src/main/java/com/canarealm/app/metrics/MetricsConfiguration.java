// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.storage.JdbcMetricsQueries;
import com.canarealm.core.config.KeycloakTarget;
import io.micrometer.core.instrument.config.MeterFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "canarealm.metrics.enabled")
public class MetricsConfiguration {

    public static final String ENDPOINT = "/prometheus";

    static final String CLIENT_HOST_TAG = "client.name";

    private static final Logger log = LoggerFactory.getLogger(MetricsConfiguration.class);

    public static String basePath(Environment environment) {
        String base = environment.getProperty("management.endpoints.web.base-path", "/actuator").strip();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    @Bean
    MetricsToken metricsToken(MetricsProperties properties, Environment environment) {
        String management = environment.getProperty("management.server.port", "").strip();
        String server = environment.getProperty("server.port", "8080").strip();
        if (!management.isEmpty() && !management.equals(server)) {
            throw new InvalidMetricsConfigurationException("management.server.port is set, but Canarealm serves its"
                    + " metrics on the application port only; remove management.server.port (MANAGEMENT_SERVER_PORT)"
                    + " while canarealm.metrics.enabled is true");
        }
        String mapping = environment.getProperty("management.endpoints.web.path-mapping.prometheus", "").strip();
        if (!mapping.isEmpty() && !mapping.replaceAll("^/+|/+$", "").equals(ENDPOINT.substring(1))) {
            throw new InvalidMetricsConfigurationException("management.endpoints.web.path-mapping.prometheus is"
                    + " set, but Canarealm protects the metrics at " + basePath(environment) + ENDPOINT + " only; remove the"
                    + " path mapping while canarealm.metrics.enabled is true");
        }
        MetricsToken token = MetricsToken.of(properties.token());
        log.info("Prometheus metrics are on at {}{} (bearer token required)", basePath(environment), ENDPOINT);
        return token;
    }

    @Bean
    MeterFilter hideClientHosts() {
        return MeterFilter.ignoreTags(CLIENT_HOST_TAG);
    }

    @Bean
    JdbcMetricsQueries metricsQueries(JdbcClient jdbc) {
        return new JdbcMetricsQueries(jdbc);
    }

    @Bean
    CheckMetrics checkMetrics(KeycloakTarget target) {
        return new CheckMetrics(target.realm());
    }

    @Bean
    StoredMetrics storedMetrics(JdbcMetricsQueries queries, KeycloakTarget target, AlertChannels channels) {
        return new StoredMetrics(queries, target.url(), channels.names());
    }
}
