// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

public class IncompleteRealmReadException extends KeycloakApiException {

    public IncompleteRealmReadException(String message) {
        super(message);
    }
}
