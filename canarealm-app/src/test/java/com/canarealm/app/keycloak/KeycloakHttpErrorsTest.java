// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

class KeycloakHttpErrorsTest {

    private static Throwable chain(Throwable... causes) {
        Throwable outer = null;
        for (int i = causes.length - 1; i >= 0; i--) {
            if (outer != null) {
                causes[i].initCause(outer);
            }
            outer = causes[i];
        }
        return new ResourceAccessException("I/O error on GET request for \"http://localhost:8180/x\"", (IOException) outer);
    }

    @Test
    void aRefusedConnectionIsNamedAsAConnectFailure() {
        Throwable refused = chain(new ConnectException(), new ConnectException(), new ClosedChannelException());

        assertThat(KeycloakHttpErrors.reason(refused)).isEqualTo("ConnectException");
    }

    @Test
    void anUnknownHostIsNamedAsSuch() {
        ConnectException connect = new ConnectException();
        connect.initCause(new UnresolvedAddressException());

        assertThat(KeycloakHttpErrors.reason(new ResourceAccessException("x", connect)))
                .isEqualTo("UnresolvedAddressException");
    }

    @Test
    void timeoutsSayWhichTimeoutStruck() {
        Throwable connectTimeout = chain(new HttpConnectTimeoutException("HTTP connect timed out"),
                new ConnectException("HTTP connect timed out"));
        Throwable readTimeout = chain(new HttpTimeoutException("Request cancelled"));

        assertThat(KeycloakHttpErrors.reason(connectTimeout)).isEqualTo("HttpConnectTimeoutException: HTTP connect timed out");
        assertThat(KeycloakHttpErrors.reason(readTimeout))
                .isEqualTo("HttpTimeoutException: no answer within spring.http.clients.read-timeout");
    }

    @Test
    void otherFailuresAreNamedByTheirDeepestCause() {
        Throwable eof = chain(new IOException("EOF reached while reading"), new EOFException("EOF reached while reading"));

        assertThat(KeycloakHttpErrors.reason(eof)).isEqualTo("EOFException: EOF reached while reading");
        assertThat(KeycloakHttpErrors.unreachable(URI.create("http://localhost:8180"), (Exception) eof).getMessage())
                .isEqualTo("Keycloak is not reachable at http://localhost:8180 (EOFException: EOF reached while reading)");
    }
}
