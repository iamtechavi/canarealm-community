// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

public class ClientCredentialsLogin {

    private final RestClient http;
    private final URI tokenUri;

    public ClientCredentialsLogin(RestClient http, KeycloakTarget target) {
        this(http, URI.create(target.realmUri() + "/protocol/openid-connect/token"));
    }

    public ClientCredentialsLogin(RestClient http, URI tokenUri) {
        this.http = http;
        this.tokenUri = tokenUri;
    }

    public TokenAnswer login(ClientCredentials client) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        JsonNode response;
        try {
            response = http.post()
                    .uri(tokenUri)
                    .headers(headers -> headers.setBasicAuth(HttpHeaders.encodeBasicAuth(
                            formEncode(client.clientId()), formEncode(client.clientSecret()), StandardCharsets.UTF_8)))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .onStatus(HttpStatusCode::is3xxRedirection, (ignored, redirect) -> {
                        throw new LoginFailure(LoginFailure.Kind.REDIRECT, redirect.getStatusCode().value(), "", "", null);
                    })
                    .body(JsonNode.class);
        } catch (HttpStatusCodeException e) {
            JsonNode body = errorBody(e);
            throw new LoginFailure(e.getStatusCode().value() == 404 ? LoginFailure.Kind.NOT_FOUND
                    : LoginFailure.Kind.REJECTED, e.getStatusCode().value(),
                    safe(body.path("error").asString(""), "[A-Za-z0-9_.-]{1,64}"),
                    safe(body.path("error_description").asString(""), "[A-Za-z0-9 _.,:;'()/-]{1,200}"), null);
        } catch (ResourceAccessException e) {
            throw new LoginFailure(LoginFailure.Kind.UNREACHABLE, 0, "", "", e);
        } catch (RestClientException e) {
            throw new LoginFailure(LoginFailure.Kind.UNREADABLE, 0, e.getClass().getSimpleName(), "", null);
        }
        String accessToken = response == null ? "" : response.path("access_token").asString("");
        if (accessToken.isBlank()) {
            throw new LoginFailure(LoginFailure.Kind.NO_TOKEN, 200, "", "", null);
        }
        return new TokenAnswer(accessToken, response.path("expires_in").asLong(0));
    }

    private static JsonNode errorBody(HttpStatusCodeException e) {
        try {
            JsonNode body = e.getResponseBodyAs(JsonNode.class);
            return body == null ? MissingNode.getInstance() : body;
        } catch (RuntimeException ignored) {
            return MissingNode.getInstance();
        }
    }

    private static String safe(String value, String pattern) {
        return value.matches(pattern) ? value : "";
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public record TokenAnswer(String accessToken, long expiresIn) {

        @Override
        public String toString() {
            return "TokenAnswer[accessToken=******, expiresIn=" + expiresIn + "]";
        }
    }

    public static final class LoginFailure extends RuntimeException {

        public enum Kind {
            REJECTED,
            NOT_FOUND,
            REDIRECT,
            UNREACHABLE,
            UNREADABLE,
            NO_TOKEN
        }

        private final Kind kind;
        private final int status;
        private final String error;
        private final String description;
        private final Exception failure;

        LoginFailure(Kind kind, int status, String error, String description, Exception failure) {
            super(kind + " " + status + (error.isEmpty() ? "" : " " + error));
            this.kind = kind;
            this.status = status;
            this.error = error;
            this.description = description;
            this.failure = failure;
        }

        public Kind kind() {
            return kind;
        }

        public int status() {
            return status;
        }

        public String error() {
            return error;
        }

        public String description() {
            return description;
        }

        public Exception failure() {
            return failure;
        }

        public String detail() {
            return "HTTP " + status + (error.isEmpty() ? "" : ", error '" + error + "'");
        }
    }
}
