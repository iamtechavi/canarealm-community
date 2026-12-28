// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class KeycloakClockTest {

    private final MutableClock clock = new MutableClock();
    private final AtomicLong nanos = new AtomicLong(1_000_000_000L);
    private final KeycloakClock keycloak = new KeycloakClock(clock, nanos::get);

    @Test
    void withoutATokenThereIsNoEstimate() {
        assertThat(keycloak.estimateNow()).isEmpty();
        assertThat(keycloak.offset()).isEmpty();
    }

    @Test
    void theEstimateMovesOnWithTheMonotonicClockAndIgnoresTheWallClock() {
        Instant issued = clock.instant().plus(Duration.ofDays(2));
        keycloak.observed(KeycloakClock.READER, issued);

        nanos.addAndGet(Duration.ofMinutes(10).toNanos());
        clock.advance(Duration.ofDays(-40));

        assertThat(keycloak.estimateNow()).contains(issued.plus(Duration.ofMinutes(10)));
        assertThat(keycloak.offset()).contains(Duration.ofDays(2));
    }

    @Test
    void theLaterSourceWins() {
        Instant now = clock.instant();
        keycloak.observed(KeycloakClock.READER, now.minusSeconds(30));
        keycloak.observed(KeycloakClock.CANARY, now.plusSeconds(90));

        assertThat(keycloak.estimateNow()).contains(now.plusSeconds(90));
        assertThat(keycloak.offset()).contains(Duration.ofSeconds(90));
    }

    @Test
    void tokensWithoutAnIssueTimeChangeNothing() {
        keycloak.observedToken(KeycloakClock.CANARY, "opaque");

        assertThat(keycloak.estimateNow()).isEmpty();
    }
}
