// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

class ReaderTokenProviderTest {

    static final String SECRET = "reader-secret-for-tests";
    static final String TOKEN_URL = "http://localhost:8180/realms/shop/protocol/openid-connect/token";
    static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", SECRET),
            new ClientCredentials("canarealm-canary", "canary-secret-for-tests"),
            Duration.ofMinutes(5));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final MutableClock clock = new MutableClock();
    private final ReaderTokenProvider tokens = new ReaderTokenProvider(builder.build(), TARGET, clock);

    static ResponseActions expectTokenRequest(MockRestServiceServer server) {
        return server.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST));
    }

    static String tokenResponse(String token, int expiresIn) {
        return "{\"access_token\":\"" + token + "\",\"expires_in\":" + expiresIn + ",\"token_type\":\"Bearer\"}";
    }

    @Test
    void logsInWithClientCredentialsAndKeepsTheSecretOutOfTheBody() {
        String basic = Base64.getEncoder().encodeToString(("canarealm-reader:" + SECRET).getBytes(StandardCharsets.UTF_8));
        expectTokenRequest(server)
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + basic))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("grant_type=client_credentials"))
                .andRespond(withSuccess(tokenResponse("t1", 300), MediaType.APPLICATION_JSON));

        assertThat(tokens.token()).isEqualTo("t1");
        server.verify();
    }

    @Test
    void eachNewTokenTellsTheKeycloakClockItsIssueTime() {
        KeycloakClock keycloak = new KeycloakClock(clock);
        ReaderTokenProvider observed = new ReaderTokenProvider(builder.build(), TARGET, clock, keycloak);
        String jwt = TokenClaimsTest.jwt("{\"iat\":" + clock.instant().plusSeconds(3600).getEpochSecond() + "}");
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse(jwt, 300), MediaType.APPLICATION_JSON));

        assertThat(observed.token()).isEqualTo(jwt);
        assertThat(observed.token()).isEqualTo(jwt);
        assertThat(keycloak.offset()).contains(Duration.ofSeconds(3600));
        server.verify();
    }

    @Test
    void cachesTheTokenUntilShortlyBeforeItExpires() {
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t1", 300), MediaType.APPLICATION_JSON));
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t2", 300), MediaType.APPLICATION_JSON));

        assertThat(tokens.token()).isEqualTo("t1");
        clock.advance(Duration.ofSeconds(269));
        assertThat(tokens.token()).isEqualTo("t1");
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.token()).isEqualTo("t2");
        server.verify();
    }

    @Test
    void aShortLivedTokenIsRenewedAtHalfItsLifetime() {
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t1", 20), MediaType.APPLICATION_JSON));
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t2", 20), MediaType.APPLICATION_JSON));

        assertThat(tokens.token()).isEqualTo("t1");
        clock.advance(Duration.ofSeconds(9));
        assertThat(tokens.token()).isEqualTo("t1");
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.token()).isEqualTo("t2");
    }

    @Test
    void invalidateForcesANewLogin() {
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t1", 300), MediaType.APPLICATION_JSON));
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse("t2", 300), MediaType.APPLICATION_JSON));

        assertThat(tokens.token()).isEqualTo("t1");
        tokens.invalidate();
        assertThat(tokens.token()).isEqualTo("t2");
        server.verify();
    }

    @Test
    void aRejectedLoginNamesTheClientButNeverTheSecret() {
        expectTokenRequest(server).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"unauthorized_client\",\"error_description\":\"Invalid client or Invalid client credentials\"}"));

        Throwable failure = catchThrowable(tokens::token);

        assertThat(failure).isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("rejected reader client 'canarealm-reader'")
                .hasMessageContaining("HTTP 401, error 'unauthorized_client'")
                .hasMessageContaining("canarealm.keycloak.reader.client-secret")
                .hasMessageNotContaining(SECRET);
        assertThat(failure.getCause()).isNull();
    }

    @Test
    void anUnreachableKeycloakIsReportedWithItsUrl() {
        expectTokenRequest(server).andRespond(request -> {
            throw new IOException("Connection refused");
        });

        assertThat(catchThrowable(tokens::token))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessage("Keycloak is not reachable at http://localhost:8180 (IOException: Connection refused)");
    }

    @Test
    void aRedirectIsNotFollowedAndNamesTheUrlSetting() {
        expectTokenRequest(server).andRespond(withStatus(HttpStatus.FOUND)
                .location(URI.create("https://login.example.com/?client_secret=leak")));

        assertThat(catchThrowable(tokens::token))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageStartingWith("the token request of reader client 'canarealm-reader' was answered with a"
                        + " redirect (HTTP 302)")
                .hasMessageContaining("canarealm.keycloak.url")
                .hasMessageNotContaining("login.example.com")
                .hasMessageNotContaining(SECRET);
        server.verify();
    }

    @Test
    void aResponseWithoutATokenIsAnError() {
        expectTokenRequest(server).andRespond(withSuccess("{\"expires_in\":300}", MediaType.APPLICATION_JSON));

        assertThat(catchThrowable(tokens::token))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("has no access_token");
    }

    @Test
    void anUnknownRealmIsReportedAsSuch() {
        expectTokenRequest(server).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(catchThrowable(tokens::token)).hasMessageContaining("is the realm name correct");
    }
}
