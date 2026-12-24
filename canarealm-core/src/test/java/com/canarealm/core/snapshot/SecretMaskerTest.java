// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.Json.object;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

class SecretMaskerTest {

    private static final String KNOWN = "reader-secret-value-1234";

    private final SecretMasker masker = new SecretMasker(List.of(KNOWN));

    @ParameterizedTest
    @ValueSource(strings = {
            "secret", "clientSecret", "password", "bindCredential", "privateKey", "saml.signing.private.key",
            "saml.encryption.private.key", "registrationAccessToken", "authTokenClientSecret", "client.secret.rotated",
            "keystorePassword", "keyPassword", "apiKey", "api_key", "SMTP_PASSWORD", "aws.secret.key", "db-pwd",
            "apiToken", "x-auth-token", "bearerToken"})
    void recognisesSecretKeys(String key) {
        assertThat(SecretMasker.isSecretKey(key)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "passwordPolicy", "resetPasswordAllowed", "requiredCredentials", "client.secret.creation.time",
            "client.secret.rotated.expiration.time", "jwt.credential.certificate", "accessTokenLifespan",
            "access.token.claim", "client_credentials.use_refresh_token", "webAuthnPolicyPasswordlessRpEntityName",
            "validatePasswordPolicy", "clientAuthMethod", "secretSize", "publicKey", "certificate", "name",
            "storeToken", "use.refresh.tokens", "authTokenUrl", "authTokenScope", "bearerOnly"})
    void leavesLookAlikeKeysAlone(String key) {
        assertThat(SecretMasker.isSecretKey(key)).isFalse();
    }

    @Test
    void masksSecretValuesAtAnyDepth() {
        ObjectNode node = object("""
                {'secret': 'abc', 'smtpServer': {'password': 'p', 'user': 'u'},
                 'identityProviders': [{'config': {'clientSecret': 'x', 'clientId': 'corp'}}],
                 'config': {'bindCredential': ['ldap-pass'], 'bindDn': ['cn=admin']},
                 'attributes': {'saml.signing.private.key': 'MIIE', 'saml.signing.certificate': 'MIIC'}}
                """);

        masker.mask(node);

        assertThat(CanonicalJson.write(node)).isEqualTo(CanonicalJson.write(object("""
                {'secret': '**********', 'smtpServer': {'password': '**********', 'user': 'u'},
                 'identityProviders': [{'config': {'clientSecret': '**********', 'clientId': 'corp'}}],
                 'config': {'bindCredential': ['**********'], 'bindDn': ['cn=admin']},
                 'attributes': {'saml.signing.private.key': '**********', 'saml.signing.certificate': 'MIIC'}}
                """)));
    }

    @Test
    void keepsMasksVaultReferencesEmptyValuesBooleansAndNulls() {
        ObjectNode node = object("""
                {'secret': '**********', 'clientSecret': '${vault.corp_secret}', 'password': '', 'apiKey': null,
                 'keyPassword': true}
                """);
        String before = CanonicalJson.write(node);

        masker.mask(node);

        assertThat(CanonicalJson.write(node)).isEqualTo(before);
    }

    @Test
    void masksNumbersUnderSecretKeys() {
        ObjectNode node = object("{'pin': 1, 'password': 1234}");

        masker.mask(node);

        assertThat(node.path("password").stringValue()).isEqualTo(SecretMasker.MASK);
        assertThat(node.path("pin").asInt()).isEqualTo(1);
    }

    @Test
    void masksAConfiguredSecretWhereverItAppears() {
        ObjectNode node = object("""
                {'description': 'copied %s by mistake', 'redirectUris': ['%s'], 'claim.value': '%s'}
                """.formatted(KNOWN, KNOWN, KNOWN));

        masker.mask(node);

        assertThat(CanonicalJson.write(node)).doesNotContain(KNOWN);
        assertThat(node.path("redirectUris").get(0).stringValue()).isEqualTo(SecretMasker.MASK);
    }

    @Test
    void doesNotTreatClientIdsInRoleMapsAsKeyNames() {
        ObjectNode node = object("""
                {'clientRoles': {'my-secret-app': ['viewer']},
                 'clientMappings': {'app-password-reset': {'client': 'app-password-reset', 'mappings': [{'name': 'x'}]}}}
                """);
        String before = CanonicalJson.write(node);

        masker.mask(node);

        assertThat(CanonicalJson.write(node)).isEqualTo(before);
    }

    @Test
    void neverReplacesAWholeObject() {
        ObjectNode node = object("{'secret': {'value': 'x', 'password': 'y'}}");

        masker.mask(node);

        assertThat(node.path("secret").isObject()).isTrue();
        assertThat(node.path("secret").path("password").stringValue()).isEqualTo(SecretMasker.MASK);
    }

    @Test
    void findsAConfiguredSecretAnywhereInATree() {
        SecretMasker quoted = new SecretMasker(List.of("se\"cret\\value"));

        assertThat(masker.containsKnownSecret(object("{'a': [{'b': 'x %s y'}]}".formatted(KNOWN)))).isTrue();
        assertThat(masker.containsKnownSecret(object("{'attributes': {'%s': 'x'}}".formatted(KNOWN)))).isTrue();
        assertThat(masker.containsKnownSecret(object("{'a': [{'b': 'reader-secret'}], 'c': 1}"))).isFalse();
        assertThat(quoted.containsKnownSecret(object("{'a': ['x']}").put("b", "a se\"cret\\value"))).isTrue();
    }

    @Test
    void aShortConfiguredSecretIsFoundInATreeOnlyAsAWholeValueOrKey() {
        SecretMasker shortSecret = new SecretMasker(List.of("abc"));

        assertThat(shortSecret.containsKnownSecret(object("{'name': 'abcdef', 'list': ['xabc']}"))).isFalse();
        assertThat(shortSecret.containsKnownSecret(object("{'list': ['x', 'abc']}"))).isTrue();
        assertThat(shortSecret.containsKnownSecret(object("{'abc': 'x'}"))).isTrue();
    }

    @Test
    void shortConfiguredSecretsAreOnlyMaskedAsWholeValues() {
        SecretMasker shortSecret = new SecretMasker(List.of("abc"));
        ObjectNode node = object("{'name': 'abc', 'description': 'abcdef'}");

        shortSecret.mask(node);

        assertThat(node.path("name").stringValue()).isEqualTo(SecretMasker.MASK);
        assertThat(node.path("description").stringValue()).isEqualTo("abcdef");
    }

    @Test
    void anEmptyOrBlankConfiguredSecretIsNoSecret() {
        SecretMasker withoutCanarySecret = new SecretMasker(Arrays.asList(KNOWN, "", "  ", null));
        ObjectNode node = object("{'name': '', 'description': 'a b', 'attributes': {'': 'x', 'key': ' '}}");

        withoutCanarySecret.mask(node);

        assertThat(node.toString()).isEqualTo(object("{'name': '', 'description': 'a b', 'attributes': {'': 'x',"
                + " 'key': ' '}}").toString());
        assertThat(withoutCanarySecret.containsKnownSecret("")).isFalse();
        assertThat(withoutCanarySecret.containsKnownSecret("  ")).isFalse();
        assertThat(withoutCanarySecret.containsKnownSecret("x %s y".formatted(KNOWN))).isTrue();
    }
}
