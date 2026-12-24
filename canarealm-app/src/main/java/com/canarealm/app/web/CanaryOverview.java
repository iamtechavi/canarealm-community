// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.time.Duration;
import java.util.List;

public record CanaryOverview(boolean enabled, String offSwitch, boolean scheduled, String clientId,
        List<String> expectations, String issuer, Duration interval, Duration initialDelay, int errorsBeforeWarning,
        Duration maxLifetime) {

    public CanaryOverview {
        offSwitch = offSwitch == null ? "" : offSwitch;
        expectations = List.copyOf(expectations);
    }
}
