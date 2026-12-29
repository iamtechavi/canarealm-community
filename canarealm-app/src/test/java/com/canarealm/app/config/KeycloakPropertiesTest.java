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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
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

    private static final Map<String, Object> BASE = Map.of("CANAREALM_KEYCLOAK_URL", "https://sso.example.com",
            "CANAREALM_KEYCLOAK_READER_CLIENTID", "canarealm-reader", "CANAREALM_KEYCLOAK_READER_CLIENTSECRET", "r-secret",
            "CANAREALM_KEYCLOAK_CANARY_CLIENTID", "canarealm-canary", "CANAREALM_KEYCLOAK_CHECKINTERVAL", "PT5M");

    private static KeycloakProperties fromEnvironment(Map<String, Object> more) {
        Map<String, Object> env = new HashMap<>(BASE);
        env.putAll(more);
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
        return new Binder(ConfigurationPropertySources.from(sources)).bind("canarealm.keycloak", KeycloakProperties.class)
                .get();
    }

    @Test
    void theSingleRealmVariableKeepsItsMeaning() {
        KeycloakProperties properties = fromEnvironment(Map.of("CANAREALM_KEYCLOAK_REALM", "shop"));

        assertThat(properties.toTarget().realm()).isEqualTo("shop");
        assertThat(properties.toTarget().readerRealm()).isEqualTo("shop");
        assertThat(properties.toTarget().readerInRealm()).isTrue();
        assertThat(properties.toRealmSettings().several()).isFalse();
        assertThat(properties.excludeRealms()).containsExactly("master");
        assertThat(properties.maxRealms()).isEqualTo(50);
    }

    @Test
    void moreRealmsComeAsACommaListOrIndexedVariables() {
        KeycloakProperties comma = fromEnvironment(Map.of("CANAREALM_KEYCLOAK_REALM", "shop",
                "CANAREALM_KEYCLOAK_REALMS", "partners, hr", "CANAREALM_KEYCLOAK_READER_REALM", "master",
                "CANAREALM_KEYCLOAK_ALLREALMS", "true", "CANAREALM_KEYCLOAK_EXCLUDEREALMS", "master,test-*",
                "CANAREALM_KEYCLOAK_MAXREALMS", "20"));

        assertThat(comma.toRealmSettings().listed()).containsExactly("shop", "partners", "hr");
        assertThat(comma.allRealms()).isTrue();
        assertThat(comma.toRealmSettings().exclude()).containsExactly("master", "test-*");
        assertThat(comma.toRealmSettings().maxRealms()).isEqualTo(20);
        assertThat(comma.toTarget().readerRealm()).isEqualTo("master");
        assertThat(comma.toTarget().readerRealmUri()).isEqualTo(URI.create("https://sso.example.com/realms/master"));

        KeycloakProperties indexed = fromEnvironment(Map.of("CANAREALM_KEYCLOAK_REALMS_0", "partners",
                "CANAREALM_KEYCLOAK_REALMS_1", "hr,east"));
        assertThat(indexed.toRealmSettings().primary()).isEqualTo("partners");
        assertThat(indexed.toRealmSettings().listed()).containsExactly("partners", "hr,east");
    }

    @Test
    void anEmptyExclusionVariableExcludesNothing() {
        KeycloakProperties properties = fromEnvironment(Map.of("CANAREALM_KEYCLOAK_REALM", "shop",
                "CANAREALM_KEYCLOAK_EXCLUDEREALMS", ""));

        assertThat(properties.toRealmSettings().exclude()).isEmpty();
    }

    @Test
    void yamlListsBindTheSameWay() {
        Map<String, Object> yaml = new HashMap<>(Map.of("canarealm.keycloak.url", "https://sso.example.com",
                "canarealm.keycloak.realm", "shop", "canarealm.keycloak.realms[0]", "partners",
                "canarealm.keycloak.realms[1]", "hr", "canarealm.keycloak.reader.client-id", "canarealm-reader",
                "canarealm.keycloak.reader.client-secret", "r-secret", "canarealm.keycloak.canary.client-id", "c",
                "canarealm.keycloak.check-interval", "PT5M"));
        KeycloakProperties properties = new Binder(new MapConfigurationPropertySource(yaml))
                .bind("canarealm.keycloak", KeycloakProperties.class).get();

        assertThat(properties.toRealmSettings().listed()).containsExactly("shop", "partners", "hr");
        assertThat(properties.realms()).isEqualTo(List.of("partners", "hr"));
    }

    @Test
    void withoutAnyRealmTheConversionNamesTheSetting() {
        assertThatIllegalArgumentException().isThrownBy(() -> fromEnvironment(Map.of()).toTarget())
                .withMessageStartingWith("no realm to watch: set canarealm.keycloak.realm (CANAREALM_KEYCLOAK_REALM)");
    }
}
