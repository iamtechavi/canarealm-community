// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryException;
import com.canarealm.core.canary.IssuedToken;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class KeycloakCanaryTokenSourceTest {

    private static final String SECRET = "canary+secret/with:special %41 é&=";
    private static final String TOKEN_URL = "http://localhost:8180/realms/shop/protocol/openid-connect/token";
    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", "reader-secret-for-tests"),
            new ClientCredentials("canarealm-canary", SECRET), Duration.ofMinutes(5));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final KeycloakCanaryTokenSource tokens = new KeycloakCanaryTokenSource(builder.build(), TARGET);

    @Test
    void logsInWithFormEncodedBasicAuthAndNeverCachesTheToken() {
        String encoded = "canarealm-canary:" + java.net.URLEncoder.encode(SECRET, StandardCharsets.UTF_8);
        String basic = Base64.getEncoder().encodeToString(encoded.getBytes(StandardCharsets.UTF_8));
        for (String token : new String[] {"t1", "t2"}) {
            server.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                    .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + basic))
                    .andExpect(content().string("grant_type=client_credentials"))
                    .andRespond(withSuccess("{\"access_token\":\"" + token + "\",\"expires_in\":300}",
                            MediaType.APPLICATION_JSON));
        }

        IssuedToken first = tokens.issue();
        IssuedToken second = tokens.issue();

        assertThat(first.accessToken()).isEqualTo("t1");
        assertThat(second.accessToken()).isEqualTo("t2");
        assertThat(first.expiresIn()).isEqualTo(300);
        assertThat(first.toString()).doesNotContain("t1");
        server.verify();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "401|invalid_client|Invalid client or Invalid client credentials|the client is unknown or disabled",
            "401|unauthorized_client|Invalid client or Invalid client credentials|the client secret is wrong, or service accounts are off",
            "401|unauthorized_client|Client not enabled to retrieve service account|the client secret is wrong, or service accounts are off",
            "401|invalid_request|User 'service-account-canarealm-canary' disabled|service account user is disabled",
            "400|invalid_scope|Invalid scopes: roles|a requested client scope is not allowed"})
    void aRefusedLoginIsAnErrorThatSaysWhy(int status, String error, String description, String hint) {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"" + error + "\",\"error_description\":\"" + description + "\"}"));

        CanaryException failure = catchThrowableOfType(CanaryException.class, tokens::issue);

        assertThat(failure.error()).isEqualTo(CanaryError.LOGIN_REFUSED);
        assertThat(failure).hasMessageContaining("refused canary client 'canarealm-canary' (HTTP " + status + ", error '"
                + error + "')").hasMessageContaining(hint).hasMessageNotContaining(SECRET);
    }

    @Test
    void anInternalKeycloakErrorIsAServerErrorAndAnUnreachableKeycloakIsUnreachable() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"unknown_error\"}"));
        server.expect(requestTo(TOKEN_URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });

        CanaryException internal = catchThrowableOfType(CanaryException.class, tokens::issue);
        CanaryException down = catchThrowableOfType(CanaryException.class, tokens::issue);

        assertThat(internal.error()).isEqualTo(CanaryError.SERVER_ERROR);
        assertThat(internal).hasMessageContaining("HTTP 500, error 'unknown_error'").hasMessageContaining("database");
        assertThat(down.error()).isEqualTo(CanaryError.UNREACHABLE);
        assertThat(down).hasMessage("Keycloak is not reachable at http://localhost:8180 (IOException: Connection refused)");
    }

    @Test
    void aWrongRealmARedirectAndAnAnswerWithoutTokenAreBadResponses() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"Realm does not exist\"}"));
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, "https://login.example.com/"));
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{\"token_type\":\"Bearer\"}", MediaType.APPLICATION_JSON));

        assertThat(catchThrowableOfType(CanaryException.class, tokens::issue)).hasMessageContaining("is the realm name correct")
                .extracting(CanaryException::error).isEqualTo(CanaryError.BAD_RESPONSE);
        assertThat(catchThrowableOfType(CanaryException.class, tokens::issue)).hasMessageContaining("redirect")
                .hasMessageNotContaining("login.example.com");
        assertThat(catchThrowableOfType(CanaryException.class, tokens::issue)).hasMessageContaining("has no access_token");
    }

    @Test
    void refusesACanaryClientWithoutASecret() {
        KeycloakTarget withoutSecret = new KeycloakTarget(TARGET.url(), TARGET.realm(), TARGET.reader(),
                new ClientCredentials("canarealm-canary", ""), TARGET.checkInterval());

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new KeycloakCanaryTokenSource(builder.build(), withoutSecret))
                .withMessage("canarealm.keycloak.canary.client-secret is not set");
    }
}
