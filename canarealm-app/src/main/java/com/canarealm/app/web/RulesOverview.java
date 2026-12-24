// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.time.Duration;
import java.util.List;

public record RulesOverview(List<Entry> rules, List<Limit> limits) {

    public record Entry(String id, String name) {
    }

    public record Limit(String name, Duration value, String property) {
    }

    public RulesOverview {
        rules = List.copyOf(rules);
        limits = List.copyOf(limits);
    }
}
