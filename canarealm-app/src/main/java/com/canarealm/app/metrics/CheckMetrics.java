// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import com.canarealm.app.check.AfterCheck;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Duration;
import java.util.Locale;

public class CheckMetrics implements AfterCheck, MeterBinder {

    static final Duration[] BUCKETS = {Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(2),
            Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(60),
            Duration.ofSeconds(120)};

    private final String firstRealm;
    private volatile MeterRegistry registry;

    public CheckMetrics(String firstRealm) {
        this.firstRealm = firstRealm;
    }

    @Override
    public void bindTo(MeterRegistry meters) {
        registry = meters;
        for (CheckOutcome outcome : CheckOutcome.values()) {
            counter(meters, firstRealm, outcome);
        }
        timer(meters, firstRealm);
    }

    @Override
    public void checked(String realm, CheckResult result) {
        MeterRegistry meters = registry;
        if (meters == null || result == null || result.outcome() == null) {
            return;
        }
        counter(meters, realm, result.outcome()).increment();
        if (result.startedAt() != null && result.finishedAt() != null) {
            timer(meters, realm).record(result.duration());
        }
    }

    private static Counter counter(MeterRegistry meters, String realm, CheckOutcome outcome) {
        return Counter.builder("canarealm.checks").description("Checks of a realm since Canarealm started, by outcome")
                .tag("realm", realm).tag("outcome", outcome.name().toLowerCase(Locale.ROOT)).register(meters);
    }

    private static Timer timer(MeterRegistry meters, String realm) {
        return Timer.builder("canarealm.check.duration").description("How long a check of a realm took")
                .tag("realm", realm).serviceLevelObjectives(BUCKETS).register(meters);
    }
}
