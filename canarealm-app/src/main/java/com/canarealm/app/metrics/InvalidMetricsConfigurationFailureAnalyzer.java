// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

class InvalidMetricsConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<InvalidMetricsConfigurationException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, InvalidMetricsConfigurationException cause) {
        return new FailureAnalysis("Invalid metrics configuration (canarealm.metrics): " + cause.getMessage(),
                "Set a long random token with CANAREALM_METRICS_TOKEN, or turn metrics off with"
                        + " CANAREALM_METRICS_ENABLED=false. See docs/metrics.md.",
                cause);
    }
}
