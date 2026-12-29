// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class KeycloakTargetTest {

    private static final ClientCredentials READER = new ClientCredentials("canarealm-reader", "reader-secret");
    private static final ClientCredentials CANARY = new ClientCredentials("canarealm-canary", "canary-secret");

    private static KeycloakTarget target(String url, String realm, Duration checkInterval) {
        return new KeycloakTarget(url == null ? null : URI.create(url), realm, READER, CANARY, checkInterval);
    }

    private static KeycloakTarget target(String url) {
        return target(url, "shop", Duration.ofMinutes(5));
    }

    @Test
    void acceptsAValidTarget() {
        KeycloakTarget target = target("http://localhost:8180");

        assertThat(target.url()).isEqualTo(URI.create("http://localhost:8180"));
        assertThat(target.realm()).isEqualTo("shop");
        assertThat(target.reader()).isEqualTo(READER);
        assertThat(target.canary()).isEqualTo(CANARY);
        assertThat(target.checkInterval()).isEqualTo(Duration.ofMinutes(5));
    }

    @Nested
    class Url {

        @Test
        void removesTrailingSlashesAndKeepsAContextPath() {
            assertThat(target("https://sso.example.com/").url()).isEqualTo(URI.create("https://sso.example.com"));
            assertThat(target("https://sso.example.com/auth//").url())
                    .isEqualTo(URI.create("https://sso.example.com/auth"));
        }

        @Test
        void isRequired() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(null))
                    .withMessage("url must be set");
        }

        @ParameterizedTest
        @ValueSource(strings = {"localhost:8180", "/realms/shop", "ftp://sso.example.com", "file:///etc/passwd"})
        void mustBeAnAbsoluteHttpUrl(String url) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(url))
                    .withMessage("url must be an absolute http or https URL");
        }

        @Test
        void rejectsHostNamesThatJavaCannotUse() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target("http://my_keycloak:8080"))
                    .withMessageContaining("valid host name")
                    .withMessageContaining("'my_keycloak:8080'");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://admin:hunter2@sso.example.com",
                "http://admin:hunter2@my_keycloak:8080",
                "ftp://admin:hunter2@sso.example.com"})
        void neverEchoesCredentials(String url) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(url))
                    .withMessageNotContaining("hunter2");
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://admin:hunter2@sso.example.com", "http://admin:hunter2@my_keycloak:8080"})
        void mustNotContainCredentials(String url) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(url))
                    .withMessage("url must not contain credentials (user info)");
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://sso.example.com?token=hunter2", "https://sso.example.com#hunter2"})
        void mustNotContainQueryOrFragmentAndDoesNotEchoThem(String url) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(url))
                    .withMessage("url must not contain a query or fragment");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://sso.example.com/realms/shop",
                "https://sso.example.com/auth/realms/shop/",
                "https://sso.example.com/admin/realms/shop"})
        void rejectsRealmAndAdminUrls(String url) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target(url))
                    .withMessageStartingWith("url must be the Keycloak base URL");
        }
    }

    @Nested
    class Realm {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void mustNotBeBlank(String realm) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target("http://localhost:8180", realm, Duration.ofMinutes(5)))
                    .withMessage("realm must not be blank");
        }

        @Test
        void mustNotHaveSurroundingWhitespace() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target("http://localhost:8180", "shop ", Duration.ofMinutes(5)))
                    .withMessageStartingWith("realm must not start or end with whitespace");
        }

        @Test
        void buildsEncodedRealmUris() {
            KeycloakTarget target = target("https://sso.example.com/auth/", "my shop", Duration.ofMinutes(5));

            assertThat(target.realmUri()).isEqualTo(URI.create("https://sso.example.com/auth/realms/my%20shop"));
            assertThat(target.adminRealmUri())
                    .isEqualTo(URI.create("https://sso.example.com/auth/admin/realms/my%20shop"));
        }
    }

    @Nested
    class Clients {

        @Test
        void areRequired() {
            URI url = URI.create("http://localhost:8180");
            Duration interval = Duration.ofMinutes(5);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new KeycloakTarget(url, "shop", null, CANARY, interval))
                    .withMessage("reader client credentials must be set");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new KeycloakTarget(url, "shop", READER, null, interval))
                    .withMessage("canary client credentials must be set");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", " id", "id\r"})
        void clientIdMustBeNonBlankWithoutSurroundingWhitespace(String clientId) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ClientCredentials(clientId, "secret"))
                    .withMessageStartingWith("clientId must not");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  "})
        void theReaderSecretMustNotBeBlank(String secret) {
            URI url = URI.create("http://localhost:8180");
            ClientCredentials reader = new ClientCredentials("canarealm-reader", secret);

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new KeycloakTarget(url, "shop", reader, CANARY, Duration.ofMinutes(5)))
                    .withMessage("clientSecret of client 'canarealm-reader' must not be blank");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t"})
        void theCanarySecretIsOptionalAndABlankOneCountsAsNotSet(String secret) {
            ClientCredentials canary = new ClientCredentials("canarealm-canary", secret);
            KeycloakTarget target = new KeycloakTarget(URI.create("http://localhost:8180"), "shop", READER, canary,
                    Duration.ofMinutes(5));

            assertThat(target.canary().clientId()).isEqualTo("canarealm-canary");
            assertThat(target.canary().clientSecret()).isEmpty();
            assertThat(target.canary().hasSecret()).isFalse();
            assertThat(target.reader().hasSecret()).isTrue();
            assertThat(CANARY.hasSecret()).isTrue();
        }

        @Test
        void secretWithACarriageReturnIsRejectedWithoutEchoingIt() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ClientCredentials("canarealm-reader", "top-secret-value\r"))
                    .withMessage("clientSecret of client 'canarealm-reader' must not start or end with whitespace")
                    .withMessageNotContaining("top-secret-value");
        }

        @Test
        void toStringMasksSecrets() {
            KeycloakTarget target = target("http://localhost:8180");

            assertThat(READER.toString()).isEqualTo("ClientCredentials[clientId=canarealm-reader, clientSecret=******]");
            assertThat(target.toString())
                    .contains("canarealm-reader", "canarealm-canary")
                    .doesNotContain("reader-secret", "canary-secret");
        }
    }

    @Nested
    class CheckInterval {

        @Test
        void isRequired() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target("http://localhost:8180", "shop", null))
                    .withMessage("checkInterval must be set");
        }

        @ParameterizedTest
        @ValueSource(strings = {"PT-1S", "PT0S", "PT9.999S"})
        void mustBeAtLeastTheMinimum(String interval) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> target("http://localhost:8180", "shop", Duration.parse(interval)))
                    .withMessageStartingWith("checkInterval must be at least PT10S");
        }

        @Test
        void acceptsTheMinimum() {
            assertThat(target("http://localhost:8180", "shop", KeycloakTarget.MIN_CHECK_INTERVAL).checkInterval())
                    .isEqualTo(Duration.ofSeconds(10));
        }
    }

    @Nested
    class SeveralRealms {

        @Test
        void aTargetForAnotherRealmSharesTheServerTheReaderAndTheInterval() {
            KeycloakTarget shop = new KeycloakTarget(URI.create("https://sso.example.com"), "shop", READER, CANARY,
                    Duration.ofMinutes(5), "master", java.util.List.of("writer-secret"));
            KeycloakTarget partners = shop.forRealm("partners", new ClientCredentials("canarealm-canary", "p-secret"));

            assertThat(partners.realm()).isEqualTo("partners");
            assertThat(partners.url()).isEqualTo(shop.url());
            assertThat(partners.reader()).isEqualTo(READER);
            assertThat(partners.checkInterval()).isEqualTo(Duration.ofMinutes(5));
            assertThat(partners.readerRealm()).isEqualTo("master");
            assertThat(partners.readerInRealm()).isFalse();
            assertThat(partners.realmUri()).isEqualTo(URI.create("https://sso.example.com/realms/partners"));
            assertThat(partners.readerRealmUri()).isEqualTo(URI.create("https://sso.example.com/realms/master"));
            assertThat(partners.adminRealmUri()).isEqualTo(URI.create("https://sso.example.com/admin/realms/partners"));
            assertThat(partners.knownSecrets()).containsExactly("reader-secret", "p-secret", "canary-secret",
                    "writer-secret");
            assertThat(shop.forRealm("hr", null).canary().hasSecret()).isFalse();
        }

        @Test
        void aReaderOfEachRealmLogsInToTheRealmItReads() {
            KeycloakTarget shop = target("https://sso.example.com");

            assertThat(shop.readerRealm()).isEqualTo("shop");
            assertThat(shop.readerInRealm()).isTrue();
            KeycloakTarget partners = shop.forRealm("partners", null);
            assertThat(partners.readerRealm()).isEqualTo("partners");
            assertThat(partners.readerRealmUri()).isEqualTo(URI.create("https://sso.example.com/realms/partners"));
        }

        @Test
        void aReaderSetToMasterStaysInMasterWhenTheFirstRealmIsMaster() {
            KeycloakTarget master = new KeycloakTarget(URI.create("https://sso.example.com"), "master", READER, CANARY,
                    Duration.ofMinutes(5), "master", java.util.List.of());

            assertThat(master.readerInRealm()).isTrue();
            assertThat(master.readerFollowsRealm()).isFalse();
            KeycloakTarget shop = master.forRealm("shop", null);
            assertThat(shop.readerRealm()).isEqualTo("master");
            assertThat(shop.readerInRealm()).isFalse();
            assertThat(shop.readerRealmUri()).isEqualTo(URI.create("https://sso.example.com/realms/master"));
            assertThat(shop.withSecrets(java.util.List.of("x")).forRealm("hr", null).readerRealm()).isEqualTo("master");
        }

        @Test
        void aReaderLeftEmptyFollowsEachRealmEvenWhenTheFirstRealmIsMaster() {
            KeycloakTarget master = new KeycloakTarget(URI.create("https://sso.example.com"), "master", READER, CANARY,
                    Duration.ofMinutes(5), " ", java.util.List.of());

            assertThat(master.readerFollowsRealm()).isTrue();
            assertThat(master.readerRealm()).isEqualTo("master");
            assertThat(master.forRealm("shop", null).readerRealm()).isEqualTo("shop");
        }

        @Test
        void theTextFormNeverShowsASecret() {
            KeycloakTarget shop = target("https://sso.example.com").withSecrets(java.util.List.of("other-secret", ""));

            assertThat(shop.toString()).doesNotContain("reader-secret", "canary-secret", "other-secret")
                    .contains("otherSecrets=1");
            assertThat(shop.knownSecrets()).containsExactly("reader-secret", "canary-secret", "other-secret");
        }

        @Test
        void aBlankReaderRealmMeansTheWatchedRealm() {
            KeycloakTarget shop = new KeycloakTarget(URI.create("https://sso.example.com"), "shop", READER, CANARY,
                    Duration.ofMinutes(5), " ", null);

            assertThat(shop.readerRealm()).isEqualTo("shop");
            assertThatIllegalArgumentException().isThrownBy(() -> new KeycloakTarget(URI.create("https://sso.example.com"),
                    "shop", READER, CANARY, Duration.ofMinutes(5), " master", null))
                    .withMessageStartingWith("reader realm must not start or end with whitespace");
        }
    }
}
