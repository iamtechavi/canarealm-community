// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.config.KeycloakTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class KeycloakTargetConfiguration {

    private static final Logger log = LoggerFactory.getLogger(KeycloakTargetConfiguration.class);

    @Bean
    KeycloakTarget keycloakTarget(KeycloakProperties properties) {
        try {
            return properties.toTarget();
        } catch (IllegalArgumentException e) {
            throw new InvalidKeycloakConfigurationException(e);
        }
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> keycloakTargetStartupLog(KeycloakTarget target) {
        String canary = target.canary().hasSecret() ? ", canary client '" + target.canary().clientId() + "'" : "";
        return event -> log.info(
                "{} configured for realm '{}' at {} (reader client '{}'{}, check interval {})",
                CanarealmVersion.displayName(),
                target.realm(),
                target.url(),
                target.reader().clientId(),
                canary,
                target.checkInterval());
    }
}
