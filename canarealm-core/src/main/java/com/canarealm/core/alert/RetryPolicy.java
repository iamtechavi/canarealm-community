// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import java.time.Duration;
import java.util.Optional;

public record RetryPolicy(Duration firstRetry, Duration maxRetry, int maxAttempts) {

    public RetryPolicy {
        if (firstRetry == null || firstRetry.isNegative() || firstRetry.isZero()) {
            throw new IllegalArgumentException("firstRetry must be positive");
        }
        if (maxRetry == null || maxRetry.compareTo(firstRetry) < 0) {
            throw new IllegalArgumentException("maxRetry must not be shorter than firstRetry");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
    }

    public Optional<Duration> delayAfter(int failedAttempts) {
        if (failedAttempts >= maxAttempts) {
            return Optional.empty();
        }
        Duration delay = firstRetry;
        for (int i = 1; i < failedAttempts && delay.compareTo(maxRetry) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return Optional.of(delay.compareTo(maxRetry) > 0 ? maxRetry : delay);
    }
}
