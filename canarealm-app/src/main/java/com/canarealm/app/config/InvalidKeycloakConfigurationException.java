// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

public class InvalidKeycloakConfigurationException extends RuntimeException {

    public InvalidKeycloakConfigurationException(IllegalArgumentException cause) {
        super(cause.getMessage(), cause);
    }
}
