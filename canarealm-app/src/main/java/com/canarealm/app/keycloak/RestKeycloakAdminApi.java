// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.canarealm.core.keycloak.RealmNotFoundException;
import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

public class RestKeycloakAdminApi implements KeycloakAdminApi {

    private final RestClient http;
    private final KeycloakTarget target;
    private final ReaderTokenProvider tokens;

    public RestKeycloakAdminApi(RestClient http, KeycloakTarget target, ReaderTokenProvider tokens) {
        this.http = http;
        this.target = target;
        this.tokens = tokens;
    }

    @Override
    public JsonNode get(AdminRequest request) {
        try {
            return send(request);
        } catch (HttpClientErrorException.Unauthorized first) {
            tokens.invalidate();
            try {
                return send(request);
            } catch (HttpClientErrorException.Unauthorized second) {
                throw new KeycloakApiException(request + " was rejected with HTTP 401 even with a new token. Check that"
                        + " the reader client" + (target.readerInRealm() ? "" : " of realm " + target.readerRealm())
                        + " has the client scope kc-admin-api and that canarealm.keycloak.url is the URL Keycloak uses as"
                        + " its hostname (" + target.url() + ")");
            }
        }
    }

    private JsonNode send(AdminRequest request) {
        URI uri = request.resolve(target.adminRealmUri());
        String token = tokens.token();
        try {
            JsonNode body = http.get()
                    .uri(uri)
                    .headers(headers -> headers.setBearerAuth(token))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .onStatus(HttpStatusCode::is3xxRedirection, (ignored, response) -> {
                        throw KeycloakHttpErrors.redirected(request.toString(), response.getStatusCode().value(),
                                target.url());
                    })
                    .body(JsonNode.class);
            return body == null ? MissingNode.getInstance() : body;
        } catch (HttpClientErrorException.Unauthorized e) {
            throw e;
        } catch (HttpClientErrorException.Forbidden e) {
            throw new KeycloakAccessDeniedException(request);
        } catch (HttpClientErrorException.NotFound e) {
            if (request.path().isEmpty()) {
                throw new RealmNotFoundException("realm '" + target.realm() + "' was not found at " + target.url()
                        + " (HTTP 404)");
            }
            throw new KeycloakApiException(request + " failed with HTTP 404");
        } catch (HttpStatusCodeException e) {
            throw new KeycloakApiException(request + " failed with HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw KeycloakHttpErrors.unreachable(target.url(), e);
        } catch (RestClientException e) {
            throw new KeycloakApiException(request + " returned a response that is not JSON ("
                    + e.getClass().getSimpleName() + ")");
        }
    }
}
