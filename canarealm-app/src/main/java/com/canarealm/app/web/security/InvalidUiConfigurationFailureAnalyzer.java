// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

class InvalidUiConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<InvalidUiConfigurationException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidUiConfigurationException cause) {
        return new FailureAnalysis(
                "Invalid web interface configuration (canarealm.ui): " + cause.getMessage(),
                "Correct the canarealm.ui setting named above, for example CANAREALM_UI_ADMIN_PASSWORD. A password is"
                        + " written as {bcrypt}<hash> or, for a lab, {noop}<password>. See docs/web-ui.md.",
                cause);
    }
}
