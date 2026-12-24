// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    private final RetryPolicy policy = new RetryPolicy(Duration.ofSeconds(30), Duration.ofMinutes(30), 10);

    @Test
    void theDelayDoublesUpToTheMaximum() {
        assertThat(policy.delayAfter(1)).contains(Duration.ofSeconds(30));
        assertThat(policy.delayAfter(2)).contains(Duration.ofMinutes(1));
        assertThat(policy.delayAfter(3)).contains(Duration.ofMinutes(2));
        assertThat(policy.delayAfter(6)).contains(Duration.ofMinutes(16));
        assertThat(policy.delayAfter(7)).contains(Duration.ofMinutes(30));
        assertThat(policy.delayAfter(9)).contains(Duration.ofMinutes(30));
    }

    @Test
    void itGivesUpAfterTheLastAttempt() {
        assertThat(policy.delayAfter(10)).isEmpty();
        assertThat(policy.delayAfter(11)).isEmpty();
        assertThat(new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(1), 1).delayAfter(1)).isEmpty();
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThatThrownBy(() -> new RetryPolicy(Duration.ZERO, Duration.ofMinutes(1), 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(Duration.ofMinutes(2), Duration.ofMinutes(1), 3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(Duration.ofMinutes(1), Duration.ofMinutes(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
