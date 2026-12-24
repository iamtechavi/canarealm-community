// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("canarealm.keycloak")
public record KeycloakProperties(
        @NotNull URI url,
        @NotBlank String realm,
        @Valid @NotNull Client reader,
        @Valid @NotNull CanaryClient canary,
        @NotNull Duration checkInterval) {

    public KeycloakTarget toTarget() {
        return new KeycloakTarget(url, realm, reader.toCredentials(), canary.toCredentials(), checkInterval);
    }

    public record Client(@NotBlank String clientId, @NotBlank String clientSecret) {

        ClientCredentials toCredentials() {
            return new ClientCredentials(clientId, clientSecret);
        }

        @Override
        public String toString() {
            return "Client[clientId=" + clientId + ", clientSecret=******]";
        }
    }

    public record CanaryClient(String clientId, String clientSecret) {

        public static final String DEFAULT_CLIENT_ID = "canarealm-canary";

        public CanaryClient {
            clientId = clientId == null || clientId.isBlank() ? DEFAULT_CLIENT_ID : clientId;
        }

        ClientCredentials toCredentials() {
            return new ClientCredentials(clientId, clientSecret);
        }

        @Override
        public String toString() {
            return "CanaryClient[clientId=" + clientId + ", clientSecret=******]";
        }
    }
}
