// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.keycloak.MutableClock;
import com.canarealm.app.web.security.LoginAttempts.Verdict;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class LoginAttemptsTest {

    private final MutableClock clock = new MutableClock();
    private final LoginAttempts attempts = new LoginAttempts(5, Duration.ofMinutes(1), Duration.ofMinutes(15), clock);

    @Test
    void fiveFailuresLockTheUsernameFromThatAddressForAMinute() {
        for (int i = 0; i < 4; i++) {
            assertThat(attempts.failed("admin", "10.0.0.1")).isEmpty();
        }
        assertThat(attempts.failed("Admin", "10.0.0.1")).contains(Duration.ofMinutes(1));

        assertThat(attempts.lockedFor("ADMIN", "10.0.0.1")).contains(Duration.ofMinutes(1));
        assertThat(attempts.lockedFor("admin", "10.0.0.2")).isEmpty();
        clock.advance(Duration.ofSeconds(59));
        assertThat(attempts.lockedFor("admin", "10.0.0.1")).contains(Duration.ofSeconds(1));
        clock.advance(Duration.ofSeconds(1));
        assertThat(attempts.lockedFor("admin", "10.0.0.1")).isEmpty();
    }

    @Test
    void repeatedLockoutsDoubleUpToTheLongestLockout() {
        Duration[] expected = {Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(4), Duration.ofMinutes(8),
                Duration.ofMinutes(15), Duration.ofMinutes(15)};
        for (Duration lockout : expected) {
            for (int i = 0; i < 4; i++) {
                attempts.failed("admin", "10.0.0.1");
            }
            assertThat(attempts.failed("admin", "10.0.0.1")).contains(lockout);
            clock.advance(lockout);
        }
    }

    @Test
    void aSuccessForgetsTheFailuresAndAQuietPeriodForgetsTheLockouts() {
        for (int i = 0; i < 4; i++) {
            attempts.failed("admin", "10.0.0.1");
        }
        attempts.succeeded("admin", "10.0.0.1");
        assertThat(attempts.failed("admin", "10.0.0.1")).isEmpty();

        for (int i = 0; i < 4; i++) {
            attempts.failed("admin", "10.0.0.1");
        }
        clock.advance(Duration.ofMinutes(31));
        for (int i = 0; i < 4; i++) {
            attempts.failed("admin", "10.0.0.1");
        }
        assertThat(attempts.failed("admin", "10.0.0.1")).contains(Duration.ofMinutes(1));
    }

    @Test
    void oneAddressTryingManyUsernamesIsLockedAsAWhole() {
        for (int i = 0; i < 19; i++) {
            assertThat(attempts.failed("user" + i, "10.0.0.9")).isEmpty();
        }
        assertThat(attempts.failed("user19", "10.0.0.9")).contains(Duration.ofMinutes(1));
        assertThat(attempts.lockedFor("admin", "10.0.0.9")).isPresent();
        assertThat(attempts.lockedFor("admin", "10.0.0.10")).isEmpty();
    }

    @Test
    void parallelAttemptsReserveTheirPlaceSoNoMoreThanTheLimitAreChecked() {
        for (int i = 0; i < 5; i++) {
            assertThat(attempts.begin("admin", "10.0.0.5").verdict()).isEqualTo(Verdict.CHECK);
        }
        assertThat(attempts.begin("admin", "10.0.0.5").verdict()).isEqualTo(Verdict.BUSY);
        attempts.abandoned("admin", "10.0.0.5");
        assertThat(attempts.begin("admin", "10.0.0.5").verdict()).isEqualTo(Verdict.CHECK);
        for (int i = 0; i < 4; i++) {
            assertThat(attempts.failed("admin", "10.0.0.5")).isEmpty();
        }
        assertThat(attempts.failed("admin", "10.0.0.5")).contains(Duration.ofMinutes(1));
        LoginAttempts.Admission locked = attempts.begin("admin", "10.0.0.5");
        assertThat(locked.verdict()).isEqualTo(Verdict.LOCKED);
        assertThat(locked.delay()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void wrongPasswordsFromManyAddressesSlowTheUserNameDownWithoutLockingIt() {
        for (int i = 0; i < 20; i++) {
            LoginAttempts.Admission admission = attempts.begin("admin", "10.2.0." + i);
            assertThat(admission.verdict()).isEqualTo(Verdict.CHECK);
            assertThat(admission.delay()).isZero();
            attempts.failed("admin", "10.2.0." + i);
        }
        LoginAttempts.Admission first = attempts.begin("admin", "10.2.1.1");
        assertThat(first.verdict()).isEqualTo(Verdict.CHECK);
        assertThat(first.delay()).isEqualTo(Duration.ofSeconds(12));
        assertThat(first.throttleStarted()).isTrue();
        LoginAttempts.Admission second = attempts.begin("ADMIN", "10.2.1.2");
        assertThat(second.delay()).isEqualTo(Duration.ofSeconds(24));
        assertThat(second.throttleStarted()).isFalse();
        assertThat(attempts.begin("admin", "10.2.1.3").verdict()).isEqualTo(Verdict.BUSY);
        assertThat(attempts.begin("someone", "10.2.1.4").delay()).isZero();
        assertThat(attempts.lockedFor("admin", "10.2.1.5")).isEmpty();

        attempts.succeeded("admin", "10.2.1.1");
        attempts.failed("admin", "10.2.1.2");
        clock.advance(Duration.ofSeconds(24));
        assertThat(attempts.begin("admin", "10.2.1.3").delay()).isZero();
        clock.advance(Duration.ofMinutes(5));
        assertThat(attempts.begin("admin", "10.2.1.6").throttleStarted()).isFalse();
    }

    @Test
    void longUserNamesAndAddressesAreKeptAsShortKeys() {
        String huge = "A".repeat(2_000_000);
        for (int i = 0; i < 4; i++) {
            assertThat(attempts.failed(huge, "10.3.0.1")).isEmpty();
        }
        assertThat(attempts.failed(huge.toLowerCase(), "10.3.0.1")).contains(Duration.ofMinutes(1));
        attempts.begin(huge + "b", "f".repeat(100_000));
        attempts.failed(huge + "c", "f".repeat(100_000));

        assertThat(attempts.lockedFor(huge, "10.3.0.1")).isPresent();
        assertThat(attempts.longestKey()).isLessThan(200);
    }

    @Test
    void quietEntriesAreDroppedSoTheMemoryShrinksAgain() {
        for (int i = 0; i < 100; i++) {
            attempts.begin("user" + i, "10.4.0." + i);
            attempts.failed("user" + i, "10.4.0." + i);
        }
        assertThat(attempts.size()).isGreaterThanOrEqualTo(300);
        clock.advance(Duration.ofMinutes(31));
        attempts.begin("admin", "10.4.1.1");

        assertThat(attempts.size()).isEqualTo(3);
    }

    @Test
    void theMemoryIsBoundedAndTheSettingsAreChecked() {
        for (int i = 0; i < LoginAttempts.MAX_ENTRIES + 50; i++) {
            attempts.failed("user" + i, "10.1." + (i / 250) + "." + (i % 250));
        }
        assertThat(attempts.size()).isLessThanOrEqualTo(LoginAttempts.MAX_ENTRIES);
        assertThatThrownBy(() -> new LoginAttempts(0, Duration.ofMinutes(1), Duration.ofMinutes(2), clock))
                .hasMessageContaining("max-failures");
        assertThatThrownBy(() -> new LoginAttempts(5, Duration.ofMinutes(2), Duration.ofMinutes(1), clock))
                .hasMessageContaining("max-lockout");
    }
}
