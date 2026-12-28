// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryException;
import com.canarealm.core.canary.CanaryTokenSource;
import com.canarealm.core.canary.IssuedToken;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import java.net.URI;
import java.util.Locale;
import org.springframework.web.client.RestClient;

public class KeycloakCanaryTokenSource implements CanaryTokenSource {

    private final ClientCredentialsLogin login;
    private final URI serverUrl;
    private final ClientCredentials canary;
    private final KeycloakClock keycloakClock;

    public KeycloakCanaryTokenSource(RestClient http, KeycloakTarget target) {
        this(http, target, null);
    }

    public KeycloakCanaryTokenSource(RestClient http, KeycloakTarget target, KeycloakClock keycloakClock) {
        if (!target.canary().hasSecret()) {
            throw new IllegalArgumentException("canarealm.keycloak.canary.client-secret is not set");
        }
        this.login = new ClientCredentialsLogin(http, target);
        this.serverUrl = target.url();
        this.canary = target.canary();
        this.keycloakClock = keycloakClock;
    }

    @Override
    public IssuedToken issue() {
        try {
            ClientCredentialsLogin.TokenAnswer answer = login.login(canary);
            if (keycloakClock != null) {
                keycloakClock.observedToken(KeycloakClock.CANARY, answer.accessToken());
            }
            return new IssuedToken(answer.accessToken(), answer.expiresIn());
        } catch (ClientCredentialsLogin.LoginFailure e) {
            throw failure(e);
        }
    }

    private CanaryException failure(ClientCredentialsLogin.LoginFailure e) {
        String client = "canary client '" + canary.clientId() + "'";
        return switch (e.kind()) {
            case UNREACHABLE -> new CanaryException(CanaryError.UNREACHABLE,
                    KeycloakHttpErrors.unreachable(serverUrl, e.failure()).getMessage());
            case REDIRECT -> new CanaryException(CanaryError.BAD_RESPONSE,
                    KeycloakHttpErrors.redirected("the token request of " + client, e.status(), serverUrl).getMessage());
            case UNREADABLE -> new CanaryException(CanaryError.BAD_RESPONSE, "the token response of " + client
                    + " could not be read (" + e.error() + ")");
            case NO_TOKEN -> new CanaryException(CanaryError.BAD_RESPONSE, "the token response of " + client
                    + " has no access_token");
            case NOT_FOUND -> new CanaryException(CanaryError.BAD_RESPONSE, "the token endpoint answered HTTP 404: is the"
                    + " realm name correct and is " + serverUrl + " the Keycloak base URL?");
            case REJECTED -> rejected(e, client);
        };
    }

    private static CanaryException rejected(ClientCredentialsLogin.LoginFailure e, String client) {
        if (e.status() >= 500) {
            return new CanaryException(CanaryError.SERVER_ERROR, "the token endpoint answered " + e.detail()
                    + ": Keycloak has an internal problem, for example with its database");
        }
        String hint = switch (e.error()) {
            case "invalid_client" -> "the client is unknown or disabled, or sent no credentials";
            case "unauthorized_client" -> "the client secret is wrong, or service accounts are off for the client";
            case "invalid_scope" -> "a requested client scope is not allowed for the client";
            case "invalid_request" -> e.description().toLowerCase(Locale.ROOT).contains("disabled")
                    ? "the client's service account user is disabled" : "Keycloak did not accept the request";
            default -> "check canarealm.keycloak.canary.client-id and canarealm.keycloak.canary.client-secret";
        };
        return new CanaryException(CanaryError.LOGIN_REFUSED, "the token endpoint refused " + client + " ("
                + e.detail() + "): " + hint);
    }
}
