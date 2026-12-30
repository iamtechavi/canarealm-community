// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import java.util.Set;
import java.util.TreeSet;

public record AlertChannels(Set<String> names) {

    public AlertChannels {
        names = Set.copyOf(new TreeSet<>(names));
    }

    public static String displayName(String channel) {
        return switch (channel) {
            case "mail" -> "E-mail";
            case "telegram" -> "Telegram";
            case "slack" -> "Slack";
            case "teams" -> "Microsoft Teams";
            case "pagerduty" -> "PagerDuty";
            default -> channel;
        };
    }

    @Override
    public String toString() {
        return new TreeSet<>(names).toString();
    }
}
