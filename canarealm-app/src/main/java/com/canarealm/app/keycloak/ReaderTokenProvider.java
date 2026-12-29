// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.web.client.RestClient;

public class ReaderTokenProvider {

    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofSeconds(30);

    private static final Duration DEFAULT_LIFETIME = Duration.ofSeconds(60);

    private final ClientCredentialsLogin login;
    private final URI serverUrl;
    private final String readerRealm;
    private final boolean readerInRealm;
    private final ClientCredentials reader;
    private final Clock clock;
    private final KeycloakClock keycloakClock;
    private final ReentrantLock lock = new ReentrantLock();

    private CachedToken cached;

    public ReaderTokenProvider(RestClient http, KeycloakTarget target, Clock clock) {
        this(http, target, clock, new KeycloakClock(clock));
    }

    public ReaderTokenProvider(RestClient http, KeycloakTarget target, Clock clock, KeycloakClock keycloakClock) {
        this.login = new ClientCredentialsLogin(http, URI.create(target.readerRealmUri() + "/protocol/openid-connect/token"));
        this.serverUrl = target.url();
        this.readerRealm = target.readerRealm();
        this.readerInRealm = target.readerInRealm();
        this.reader = target.reader();
        this.clock = clock;
        this.keycloakClock = keycloakClock;
    }

    public String readerRealm() {
        return readerRealm;
    }

    public String token() {
        lock.lock();
        try {
            Instant now = clock.instant();
            if (cached == null || !now.isBefore(cached.renewAt())) {
                cached = fetch(now);
            }
            return cached.value();
        } finally {
            lock.unlock();
        }
    }

    public void invalidate() {
        lock.lock();
        try {
            cached = null;
        } finally {
            lock.unlock();
        }
    }

    private CachedToken fetch(Instant now) {
        ClientCredentialsLogin.TokenAnswer answer;
        try {
            answer = login.login(reader);
        } catch (ClientCredentialsLogin.LoginFailure e) {
            throw rejected(e);
        }
        keycloakClock.observedToken(KeycloakClock.READER, answer.accessToken());
        long expiresIn = answer.expiresIn();
        Duration lifetime = expiresIn > 0 ? Duration.ofSeconds(expiresIn) : DEFAULT_LIFETIME;
        Duration margin = lifetime.dividedBy(2).compareTo(RENEW_BEFORE_EXPIRY) < 0 ? lifetime.dividedBy(2) : RENEW_BEFORE_EXPIRY;
        return new CachedToken(answer.accessToken(), now.plus(lifetime).minus(margin));
    }

    private KeycloakApiException rejected(ClientCredentialsLogin.LoginFailure e) {
        return switch (e.kind()) {
            case REDIRECT -> KeycloakHttpErrors.redirected("the token request of reader client '" + reader.clientId() + "'",
                    e.status(), serverUrl);
            case UNREACHABLE -> KeycloakHttpErrors.unreachable(serverUrl, e.failure());
            case UNREADABLE -> new KeycloakApiException("the token response of reader client '" + reader.clientId()
                    + "' could not be read (" + e.error() + ")");
            case NO_TOKEN -> new KeycloakApiException("the token response of reader client '" + reader.clientId()
                    + "' has no access_token");
            case NOT_FOUND -> new KeycloakApiException(readerInRealm
                    ? "the token endpoint answered HTTP 404: is the realm name correct and is " + serverUrl
                            + " the Keycloak base URL?"
                    : "the token endpoint of realm " + readerRealm + " answered HTTP 404: is canarealm.keycloak.reader.realm"
                            + " the realm of the reader client, and is " + serverUrl + " the Keycloak base URL?");
            case REJECTED -> e.status() == 401 || e.status() == 400
                    ? new KeycloakApiException("the token endpoint rejected reader client '" + reader.clientId() + "' ("
                            + e.detail() + "). Check canarealm.keycloak.reader.client-id and"
                            + " canarealm.keycloak.reader.client-secret, and that the client has service accounts enabled")
                    : new KeycloakApiException("the token endpoint answered " + e.detail());
        };
    }

    private record CachedToken(String value, Instant renewAt) {

        @Override
        public String toString() {
            return "CachedToken[renewAt=" + renewAt + "]";
        }
    }
}
