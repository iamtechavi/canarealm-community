// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

class InvalidKeycloakConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<InvalidKeycloakConfigurationException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidKeycloakConfigurationException cause) {
        return new FailureAnalysis(
                "Invalid Keycloak configuration (canarealm.keycloak): " + cause.getMessage(),
                "Correct the canarealm.keycloak setting named above, for example the environment variable "
                        + "CANAREALM_KEYCLOAK_URL, CANAREALM_KEYCLOAK_REALM, CANAREALM_KEYCLOAK_REALMS or "
                        + "CANAREALM_KEYCLOAK_CHECKINTERVAL. See docs/configuration.md.",
                cause);
    }
}
