// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

public class KeycloakApiException extends RuntimeException {

    public KeycloakApiException(String message) {
        super(message);
    }

    public KeycloakApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
