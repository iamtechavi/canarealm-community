// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.canary.CanaryError;
import com.canarealm.core.canary.CanaryException;
import com.canarealm.core.canary.KeySetSource;
import com.canarealm.core.config.KeycloakTarget;
import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public class KeycloakKeySetSource implements KeySetSource {

    private static final String WHAT = "the realm's key set (GET /realms/<realm>/protocol/openid-connect/certs)";

    private final RestClient http;
    private final URI certsUri;
    private final URI serverUrl;

    public KeycloakKeySetSource(RestClient http, KeycloakTarget target) {
        this.http = http;
        this.certsUri = URI.create(target.realmUri() + "/protocol/openid-connect/certs");
        this.serverUrl = target.url();
    }

    @Override
    public String fetch() {
        String body;
        try {
            body = http.get()
                    .uri(certsUri)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .onStatus(HttpStatusCode::is3xxRedirection, (ignored, redirect) -> {
                        throw new CanaryException(CanaryError.KEYS, KeycloakHttpErrors.redirected(WHAT,
                                redirect.getStatusCode().value(), serverUrl).getMessage());
                    })
                    .body(String.class);
        } catch (HttpStatusCodeException e) {
            throw new CanaryException(CanaryError.KEYS, WHAT + " answered HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            throw new CanaryException(CanaryError.UNREACHABLE, KeycloakHttpErrors.unreachable(serverUrl, e).getMessage());
        } catch (RestClientException e) {
            throw new CanaryException(CanaryError.KEYS, WHAT + " could not be read (" + e.getClass().getSimpleName() + ")");
        }
        if (body == null || body.isBlank()) {
            throw new CanaryException(CanaryError.KEYS, WHAT + " was empty");
        }
        return body;
    }
}
