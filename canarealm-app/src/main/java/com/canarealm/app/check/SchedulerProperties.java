// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("canarealm.scheduler")
public record SchedulerProperties(@DefaultValue("true") boolean enabled, @DefaultValue("PT10S") Duration initialDelay) {

    public SchedulerProperties {
        if (initialDelay == null || initialDelay.isNegative()) {
            throw new IllegalArgumentException("canarealm.scheduler.initial-delay must not be negative");
        }
    }
}
