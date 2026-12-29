// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.util.List;
import java.util.Set;

public record ProStatus(boolean installed, String license, String licensedTo, Notice notice, String offReason,
        List<Feature> features, List<Detail> details) {

    public static final String TOKEN_CANARY = "token-canary";
    public static final String CHAT_ALERTS = "chat-alerts";
    public static final String SSO_AND_ROLES = "sso-and-roles";
    public static final String PRO_RULES = "pro-rules";
    public static final String GUIDED_UNDO = "guided-undo";
    public static final String ALL_REALMS = "all-realms";

    public record Feature(String key, String name, boolean on) {
    }

    public record Detail(String name, String value, String style) {
    }

    public record Notice(String level, String text) {

        private static final Set<String> LEVELS = Set.of("info", "warning", "danger");

        public Notice {
            text = text == null ? "" : text;
            level = level != null && LEVELS.contains(level) ? level : "warning";
        }

        public static Notice none() {
            return new Notice("info", "");
        }

        public boolean present() {
            return !text.isBlank();
        }
    }

    public ProStatus {
        license = license == null ? "" : license;
        licensedTo = licensedTo == null ? "" : licensedTo;
        notice = notice == null ? Notice.none() : notice;
        offReason = offReason == null || offReason.isBlank() ? defaultOffReason(installed) : offReason;
        features = List.copyOf(features);
        details = details == null ? List.of() : List.copyOf(details);
    }

    public ProStatus(boolean installed, String license, List<Feature> features) {
        this(installed, license, "", Notice.none(), "", features, List.of());
    }

    public static ProStatus notInThisBuild() {
        return new ProStatus(false, "Not in this build: the Pro features come with the official image", List.of());
    }

    public boolean on(String key) {
        return features.stream().anyMatch(feature -> feature.key().equals(key) && feature.on());
    }

    public boolean anyOn() {
        return features.stream().anyMatch(Feature::on);
    }

    public String offBadge() {
        return installed ? "Pro feature" : "Not in this build";
    }

    private static String defaultOffReason(boolean installed) {
        return installed ? "Needs a Canarealm Pro license."
                : "Not part of this build: it comes with the official Canarealm image.";
    }
}
