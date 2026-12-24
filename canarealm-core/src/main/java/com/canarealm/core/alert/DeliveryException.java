// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import java.time.Duration;
import java.util.Optional;

public class DeliveryException extends RuntimeException {

    private final transient Duration retryAfter;
    private final boolean permanent;

    private DeliveryException(String message, Duration retryAfter, boolean permanent) {
        super(message);
        this.retryAfter = retryAfter;
        this.permanent = permanent;
    }

    public static DeliveryException retryable(String message) {
        return new DeliveryException(message, null, false);
    }

    public static DeliveryException rateLimited(String message, Duration retryAfter) {
        return new DeliveryException(message, retryAfter, false);
    }

    public static DeliveryException permanent(String message) {
        return new DeliveryException(message, null, true);
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }

    public boolean permanent() {
        return permanent;
    }
}
