// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CheckMetricsTest {

    private static final Instant START = Instant.parse("2026-12-30T10:00:00Z");

    @Test
    void everyOutcomeOfTheFirstRealmStartsAtZeroAndChecksAreCountedPerRealm() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CheckMetrics metrics = new CheckMetrics("shop");
        metrics.checked("shop", result(CheckOutcome.CHANGED, 3));
        metrics.bindTo(registry);

        assertThat(registry.get("canarealm.checks").counters()).hasSize(3)
                .allSatisfy(counter -> assertThat(counter.count()).isZero());

        metrics.checked("shop", result(CheckOutcome.UNCHANGED, 2));
        metrics.checked("shop", result(CheckOutcome.UNCHANGED, 4));
        metrics.checked("partners", result(CheckOutcome.FAILED, 1));
        metrics.checked("shop", null);

        assertThat(registry.get("canarealm.checks").tags("realm", "shop", "outcome", "unchanged").counter().count())
                .isEqualTo(2);
        assertThat(registry.get("canarealm.checks").tags("realm", "partners", "outcome", "failed").counter().count())
                .isEqualTo(1);
        assertThat(registry.get("canarealm.check.duration").tags("realm", "shop").timer().count()).isEqualTo(2);
        assertThat(registry.get("canarealm.check.duration").tags("realm", "shop").timer().max(
                TimeUnit.SECONDS)).isEqualTo(4);
    }

    private static CheckResult result(CheckOutcome outcome, int seconds) {
        return new CheckResult(outcome, 1L, START, START.plusSeconds(seconds), 1L, 1L, null, "h", null, null);
    }
}
