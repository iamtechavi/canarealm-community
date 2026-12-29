// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import com.canarealm.app.realms.RealmSettings;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("canarealm.keycloak")
public record KeycloakProperties(
        @NotNull URI url,
        String realm,
        List<String> realms,
        boolean allRealms,
        List<String> excludeRealms,
        int maxRealms,
        @Valid @NotNull Client reader,
        @Valid @NotNull CanaryClient canary,
        @NotNull Duration checkInterval) {

    public static final List<String> DEFAULT_EXCLUDED = List.of("master");

    @ConstructorBinding
    public KeycloakProperties(@NotNull URI url, String realm, List<String> realms, @DefaultValue("false") boolean allRealms,
            List<String> excludeRealms, @DefaultValue("50") int maxRealms, @Valid @NotNull Client reader,
            @Valid @NotNull CanaryClient canary, @NotNull Duration checkInterval) {
        this.url = url;
        this.realm = realm == null ? "" : realm;
        this.realms = realms == null ? List.of() : List.copyOf(realms.stream().map(name -> name == null ? "" : name)
                .toList());
        this.allRealms = allRealms;
        this.excludeRealms = excludeRealms == null ? DEFAULT_EXCLUDED : List.copyOf(excludeRealms.stream()
                .map(name -> name == null ? "" : name).toList());
        this.maxRealms = maxRealms;
        this.reader = reader;
        this.canary = canary;
        this.checkInterval = checkInterval;
    }

    public KeycloakProperties(URI url, String realm, Client reader, CanaryClient canary, Duration checkInterval) {
        this(url, realm, List.of(), false, DEFAULT_EXCLUDED, RealmSettings.DEFAULT_MAX_REALMS, reader, canary,
                checkInterval);
    }

    @AssertTrue(message = "must name the realm to watch (CANAREALM_KEYCLOAK_REALM)")
    public boolean isRealm() {
        return !realm.isBlank() || realms.stream().anyMatch(name -> !name.isBlank());
    }

    public RealmSettings toRealmSettings() {
        return RealmSettings.of(realm, realms, allRealms, excludeRealms, maxRealms);
    }

    public KeycloakTarget toTarget() {
        RealmSettings settings = toRealmSettings();
        return new KeycloakTarget(url, settings.primary(), reader.toCredentials(), canary.toCredentials(), checkInterval,
                reader.realm(), List.of());
    }

    public record Client(@NotBlank String clientId, @NotBlank String clientSecret, String realm) {

        @ConstructorBinding
        public Client {
            realm = realm == null ? "" : realm;
        }

        public Client(String clientId, String clientSecret) {
            this(clientId, clientSecret, "");
        }

        ClientCredentials toCredentials() {
            return new ClientCredentials(clientId, clientSecret);
        }

        @Override
        public String toString() {
            return "Client[clientId=" + clientId + ", clientSecret=******" + (realm.isEmpty() ? "" : ", realm=" + realm)
                    + "]";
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
