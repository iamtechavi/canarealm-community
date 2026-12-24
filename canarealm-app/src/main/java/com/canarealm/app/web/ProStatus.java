// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.util.List;

public record ProStatus(boolean installed, String license, String warning, List<Feature> features) {

    public static final String TOKEN_CANARY = "token-canary";
    public static final String CHAT_ALERTS = "chat-alerts";
    public static final String SSO_AND_ROLES = "sso-and-roles";
    public static final String PRO_RULES = "pro-rules";
    public static final String GUIDED_UNDO = "guided-undo";

    public record Feature(String key, String name, boolean on) {
    }

    public ProStatus {
        license = license == null ? "" : license;
        warning = warning == null ? "" : warning;
        features = List.copyOf(features);
    }

    public static ProStatus notInThisBuild() {
        return new ProStatus(false, "Not in this build: the Pro features come with the official image", "", List.of());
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

    public String offReason() {
        return installed ? "Needs a Canarealm Pro license."
                : "Not part of this build: it comes with the official Canarealm image.";
    }
}
