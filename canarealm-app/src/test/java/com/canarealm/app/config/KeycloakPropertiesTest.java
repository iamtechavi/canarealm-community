// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.canarealm.app.config.KeycloakProperties.CanaryClient;
import com.canarealm.app.config.KeycloakProperties.Client;
import com.canarealm.core.config.KeycloakTarget;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class KeycloakPropertiesTest {

    private static KeycloakProperties properties(String url, Duration checkInterval) {
        return properties(url, checkInterval, "canary-secret");
    }

    private static KeycloakProperties properties(String url, Duration checkInterval, String canarySecret) {
        return new KeycloakProperties(
                URI.create(url),
                "shop",
                new Client("canarealm-reader", "reader-secret"),
                new CanaryClient("canarealm-canary", canarySecret),
                checkInterval);
    }

    @Test
    void convertsToTheCoreRecord() {
        KeycloakTarget target = properties("http://localhost:8180/", Duration.ofMinutes(5)).toTarget();

        assertThat(target.url()).isEqualTo(URI.create("http://localhost:8180"));
        assertThat(target.realm()).isEqualTo("shop");
        assertThat(target.reader().clientId()).isEqualTo("canarealm-reader");
        assertThat(target.reader().clientSecret()).isEqualTo("reader-secret");
        assertThat(target.canary().clientId()).isEqualTo("canarealm-canary");
        assertThat(target.canary().clientSecret()).isEqualTo("canary-secret");
        assertThat(target.checkInterval()).isEqualTo(Duration.ofMinutes(5));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void theCanarySecretIsOptional(String secret) {
        KeycloakTarget target = properties("http://localhost:8180", Duration.ofMinutes(5), secret).toTarget();

        assertThat(target.canary().clientId()).isEqualTo("canarealm-canary");
        assertThat(target.canary().hasSecret()).isFalse();
        assertThat(target.canary().clientSecret()).isEmpty();
        assertThat(target.reader().clientSecret()).isEqualTo("reader-secret");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void aBlankCanaryClientIdMeansTheDefaultClient(String clientId) {
        KeycloakTarget target = new KeycloakProperties(URI.create("http://localhost:8180"), "shop",
                new Client("canarealm-reader", "reader-secret"), new CanaryClient(clientId, ""),
                Duration.ofMinutes(5)).toTarget();

        assertThat(target.canary().clientId()).isEqualTo(CanaryClient.DEFAULT_CLIENT_ID).isEqualTo("canarealm-canary");
        assertThat(target.canary().hasSecret()).isFalse();
    }

    @Test
    void conversionAppliesTheCoreValidation() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("ftp://localhost", Duration.ofMinutes(5)).toTarget())
                .withMessageStartingWith("url must be an absolute http or https URL");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> properties("http://localhost:8180", Duration.ofSeconds(1)).toTarget())
                .withMessageStartingWith("checkInterval must be at least");
    }

    @Test
    void toStringMasksSecrets() {
        assertThat(properties("http://localhost:8180", Duration.ofMinutes(5)).toString())
                .contains("canarealm-reader", "canarealm-canary")
                .doesNotContain("reader-secret", "canary-secret");
    }
}
