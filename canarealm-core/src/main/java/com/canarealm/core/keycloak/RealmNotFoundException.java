// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

public class RealmNotFoundException extends KeycloakApiException {

    public RealmNotFoundException(String message) {
        super(message);
    }
}
