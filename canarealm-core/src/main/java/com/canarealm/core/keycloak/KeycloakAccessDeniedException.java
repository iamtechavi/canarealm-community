// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

public class KeycloakAccessDeniedException extends KeycloakApiException {

    private final transient AdminRequest request;

    public KeycloakAccessDeniedException(AdminRequest request) {
        super(request + " was denied (HTTP 403)");
        this.request = request;
    }

    public AdminRequest request() {
        return request;
    }
}
