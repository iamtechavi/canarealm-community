// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class KeycloakKeySetSourceTest {

    private static final String CERTS = "http://localhost:8180/realms/shop/protocol/openid-connect/certs";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final KeycloakKeySetSource keys = new KeycloakKeySetSource(builder.build(), ReaderTokenProviderTest.TARGET);

    @Test
    void readsTheRealmKeySet() {
        server.expect(requestTo(CERTS)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"keys\":[]}", MediaType.APPLICATION_JSON));

        assertThat(keys.fetch()).isEqualTo("{\"keys\":[]}");
    }

    @Test
    void failuresAreCanaryErrors() {
        server.expect(requestTo(CERTS)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(CERTS)).andRespond(request -> {
            throw new IOException("Connection refused");
        });
        server.expect(requestTo(CERTS)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        assertThat(catchThrowableOfType(CanaryException.class, keys::fetch)).hasMessageContaining("answered HTTP 404")
                .extracting(CanaryException::error).isEqualTo(CanaryError.KEYS);
        assertThat(catchThrowableOfType(CanaryException.class, keys::fetch).error()).isEqualTo(CanaryError.UNREACHABLE);
        assertThat(catchThrowableOfType(CanaryException.class, keys::fetch)).hasMessageContaining("was empty");
    }
}
