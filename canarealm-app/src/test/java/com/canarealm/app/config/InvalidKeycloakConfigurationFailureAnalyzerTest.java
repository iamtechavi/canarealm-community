// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.diagnostics.FailureAnalysis;

class InvalidKeycloakConfigurationFailureAnalyzerTest {

    private final InvalidKeycloakConfigurationFailureAnalyzer analyzer = new InvalidKeycloakConfigurationFailureAnalyzer();

    @Test
    void describesTheInvalidSettingAndTheAction() {
        InvalidKeycloakConfigurationException cause = new InvalidKeycloakConfigurationException(
                new IllegalArgumentException("checkInterval must be at least PT10S, but was PT5S"));

        FailureAnalysis analysis = analyzer.analyze(new BeanCreationException("keycloakTarget", cause));

        assertThat(analysis.getDescription())
                .isEqualTo("Invalid Keycloak configuration (canarealm.keycloak): checkInterval must be at least PT10S, but was PT5S");
        assertThat(analysis.getAction()).contains("CANAREALM_KEYCLOAK_URL", "docs/configuration.md");
        assertThat(analysis.getCause()).isSameAs(cause);
    }

    @Test
    void ignoresOtherFailures() {
        assertThat(analyzer.analyze(new IllegalArgumentException("not ours"))).isNull();
    }
}
