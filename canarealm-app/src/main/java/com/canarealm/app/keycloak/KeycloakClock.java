// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

public class KeycloakClock {

    public static final String READER = "reader";
    public static final String CANARY = "canary";

    private record Reading(Instant issuedAt, long nanosAtReceipt, Instant systemAtReceipt) {
    }

    private final Clock clock;
    private final LongSupplier nanos;
    private final Map<String, Reading> readings = new ConcurrentHashMap<>();

    public KeycloakClock(Clock clock) {
        this(clock, System::nanoTime);
    }

    public KeycloakClock(Clock clock, LongSupplier nanos) {
        this.clock = clock;
        this.nanos = nanos;
    }

    public void observedToken(String source, String accessToken) {
        TokenClaims.issuedAt(accessToken).ifPresent(issuedAt -> observed(source, issuedAt));
    }

    public void observed(String source, Instant issuedAt) {
        readings.put(source, new Reading(issuedAt, nanos.getAsLong(), clock.instant()));
    }

    public Optional<Instant> estimateNow() {
        long now = nanos.getAsLong();
        return readings.values().stream()
                .map(reading -> reading.issuedAt().plusNanos(Math.max(0, now - reading.nanosAtReceipt())))
                .max(Comparator.naturalOrder());
    }

    public Optional<Duration> offset() {
        return readings.values().stream().max(Comparator.comparing(Reading::nanosAtReceipt))
                .map(reading -> Duration.between(reading.systemAtReceipt(), reading.issuedAt()));
    }
}
