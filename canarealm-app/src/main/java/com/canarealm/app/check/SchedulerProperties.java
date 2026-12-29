// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("canarealm.scheduler")
public record SchedulerProperties(@DefaultValue("true") boolean enabled, @DefaultValue("PT10S") Duration initialDelay,
        @DefaultValue("1") int parallelChecks) {

    public static final int MAX_PARALLEL_CHECKS = 4;

    public SchedulerProperties {
        if (initialDelay == null || initialDelay.isNegative()) {
            throw new IllegalArgumentException("canarealm.scheduler.initial-delay must not be negative");
        }
        if (parallelChecks < 1 || parallelChecks > MAX_PARALLEL_CHECKS) {
            throw new IllegalArgumentException("canarealm.scheduler.parallel-checks must be from 1 to "
                    + MAX_PARALLEL_CHECKS + ", but was " + parallelChecks);
        }
    }
}
