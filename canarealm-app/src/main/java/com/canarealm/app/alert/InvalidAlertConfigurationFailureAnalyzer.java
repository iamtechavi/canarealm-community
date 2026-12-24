// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

class InvalidAlertConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<InvalidAlertConfigurationException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidAlertConfigurationException cause) {
        return new FailureAnalysis(
                "Invalid alert configuration (canarealm.alerts): " + cause.getMessage(),
                "Set the mail server with SPRING_MAIL_HOST (and SPRING_MAIL_PORT, SPRING_MAIL_USERNAME and"
                        + " SPRING_MAIL_PASSWORD if needed), or turn mail alerts off with"
                        + " CANAREALM_ALERTS_MAIL_ENABLED=false. See docs/configuration.md.",
                cause);
    }
}
