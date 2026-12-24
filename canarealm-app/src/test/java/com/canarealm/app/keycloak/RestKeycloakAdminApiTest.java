// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static com.canarealm.app.keycloak.ReaderTokenProviderTest.TARGET;
import static com.canarealm.app.keycloak.ReaderTokenProviderTest.expectTokenRequest;
import static com.canarealm.app.keycloak.ReaderTokenProviderTest.tokenResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

class RestKeycloakAdminApiTest {

    private static final String ADMIN = "http://localhost:8180/admin/realms/shop";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final ReaderTokenProvider tokens = new ReaderTokenProvider(builder.build(), TARGET, new MutableClock());
    private final RestKeycloakAdminApi api = new RestKeycloakAdminApi(builder.build(), TARGET, tokens);

    private void token(String value) {
        expectTokenRequest(server).andRespond(withSuccess(tokenResponse(value, 300), MediaType.APPLICATION_JSON));
    }

    private ResponseActions expectGet(String url, String token) {
        return server.expect(requestTo(url))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    @Test
    void sendsTheReaderTokenToTheEncodedAdminUrl() {
        token("t1");
        expectGet(ADMIN + "/authentication/flows/direct%20grant/executions?first=0&max=100", "t1")
                .andRespond(withSuccess("[{\"id\":\"e1\"}]", MediaType.APPLICATION_JSON));

        JsonNode body = api.get(AdminRequest.of("authentication", "flows", "direct grant", "executions")
                .with("first", 0).with("max", 100));

        assertThat(body.get(0).path("id").stringValue()).isEqualTo("e1");
        server.verify();
    }

    @Test
    void reusesTheCachedToken() {
        token("t1");
        expectGet(ADMIN, "t1").andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        expectGet(ADMIN + "/clients", "t1").andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        api.get(AdminRequest.of());
        api.get(AdminRequest.of("clients"));

        server.verify();
    }

    @Test
    void retriesOnceWithANewTokenAfterA401() {
        token("t1");
        expectGet(ADMIN + "/roles", "t1").andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        token("t2");
        expectGet(ADMIN + "/roles", "t2").andRespond(withSuccess("[{\"name\":\"customer\"}]", MediaType.APPLICATION_JSON));

        JsonNode roles = api.get(AdminRequest.of("roles"));

        assertThat(roles.get(0).path("name").stringValue()).isEqualTo("customer");
        server.verify();
    }

    @Test
    void aSecond401ExplainsTheUsualCauses() {
        token("t1");
        expectGet(ADMIN + "/roles", "t1").andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        token("t2");
        expectGet(ADMIN + "/roles", "t2").andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThat(catchThrowable(() -> api.get(AdminRequest.of("roles"))))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("GET /roles was rejected with HTTP 401 even with a new token")
                .hasMessageContaining("kc-admin-api");
        server.verify();
    }

    @Test
    void a403IsAccessDenied() {
        token("t1");
        expectGet(ADMIN + "/groups", "t1").andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(catchThrowable(() -> api.get(AdminRequest.of("groups"))))
                .isInstanceOf(KeycloakAccessDeniedException.class)
                .hasMessage("GET /groups was denied (HTTP 403)");
    }

    @Test
    void anUnknownRealmIsNamed() {
        token("t1");
        expectGet(ADMIN, "t1").andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(catchThrowable(() -> api.get(AdminRequest.of())))
                .hasMessage("realm 'shop' was not found at http://localhost:8180 (HTTP 404)");
    }

    @Test
    void aRedirectFailsTheReadWithAHintAboutTheUrl() {
        token("t1");
        expectGet(ADMIN, "t1").andRespond(withStatus(HttpStatus.MOVED_PERMANENTLY)
                .location(URI.create("https://localhost:8443/admin/realms/shop")));

        assertThat(catchThrowable(() -> api.get(AdminRequest.of())))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessage("GET / was answered with a redirect (HTTP 301), which Canarealm does not follow. Check that"
                        + " canarealm.keycloak.url is the Keycloak base URL with the right scheme and context path"
                        + " (http://localhost:8180)");
        server.verify();
    }

    @Test
    void serverErrorsAndNonJsonAnswersAreReadErrors() {
        token("t1");
        expectGet(ADMIN + "/clients", "t1").andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        expectGet(ADMIN + "/components", "t1").andRespond(withSuccess("<html>login</html>", MediaType.TEXT_HTML));

        assertThat(catchThrowable(() -> api.get(AdminRequest.of("clients"))))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessage("GET /clients failed with HTTP 503");
        assertThat(catchThrowable(() -> api.get(AdminRequest.of("components"))))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageStartingWith("GET /components returned a response that is not JSON");
    }
}
