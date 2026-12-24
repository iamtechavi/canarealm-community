// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import java.util.List;

public record Resolution(Outcome outcome, String reason, List<Finding> followUps) {

    public enum Outcome {
        OPEN,
        FIXED,
        GONE,
        UNKNOWN
    }

    public Resolution {
        followUps = List.copyOf(followUps);
    }

    public static Resolution open() {
        return new Resolution(Outcome.OPEN, null, List.of());
    }

    public static Resolution fixed(String reason) {
        return new Resolution(Outcome.FIXED, reason, List.of());
    }

    public static Resolution fixed(String reason, Finding followUp) {
        return new Resolution(Outcome.FIXED, reason, List.of(followUp));
    }

    public static Resolution gone(String reason) {
        return new Resolution(Outcome.GONE, reason, List.of());
    }

    public static Resolution unknown(String reason) {
        return new Resolution(Outcome.UNKNOWN, reason, List.of());
    }

    public boolean closes() {
        return outcome == Outcome.FIXED || outcome == Outcome.GONE;
    }
}
