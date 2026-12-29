// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.keycloak.KeycloakApiException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.ArrayList;
import java.util.List;

public final class KeycloakHttpErrors {

    private static final List<Class<? extends Throwable>> TELLING_CAUSES = List.of(
            UnknownHostException.class, UnresolvedAddressException.class, HttpTimeoutException.class,
            ConnectException.class);

    private KeycloakHttpErrors() {
    }

    public static KeycloakApiException unreachable(URI serverUrl, Exception failure) {
        return new KeycloakApiException("Keycloak is not reachable at " + serverUrl + " (" + reason(failure) + ")");
    }

    public static KeycloakApiException redirected(String what, int status, URI serverUrl) {
        return new KeycloakApiException(what + " was answered with a redirect (HTTP " + status + "), which Canarealm"
                + " does not follow. Check that canarealm.keycloak.url is the Keycloak base URL with the right scheme"
                + " and context path (" + serverUrl + ")");
    }

    static String reason(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null && !chain.contains(cause); cause = cause.getCause()) {
            chain.add(cause);
        }
        for (Class<? extends Throwable> type : TELLING_CAUSES) {
            for (Throwable cause : chain) {
                if (type.isInstance(cause)) {
                    return describe(cause);
                }
            }
        }
        return describe(chain.getLast());
    }

    private static String describe(Throwable cause) {
        if (cause instanceof HttpTimeoutException && !(cause instanceof HttpConnectTimeoutException)) {
            return cause.getClass().getSimpleName() + ": no answer within spring.http.clients.read-timeout";
        }
        String message = cause.getMessage();
        return cause.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
