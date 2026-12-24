// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

public final class CanaryTexts {

    private CanaryTexts() {
    }

    public static String outcome(String outcome) {
        return switch (outcome == null ? "" : outcome) {
            case "passed" -> "Passed";
            case "failed" -> "Failed";
            case "error" -> "Error";
            default -> "Unknown";
        };
    }

    public static String style(String outcome) {
        return switch (outcome == null ? "" : outcome) {
            case "passed" -> "ok";
            case "failed" -> "danger";
            case "error" -> "warning";
            default -> "neutral";
        };
    }

    public static String trigger(String trigger) {
        return "after-change".equals(trigger) ? "After a change" : "Scheduled";
    }

    public static String error(String kind) {
        return switch (kind == null ? "" : kind) {
            case "unreachable" -> "Keycloak is not reachable";
            case "server-error" -> "Keycloak answers with an internal error";
            case "login-refused" -> "Keycloak refused the canary login";
            case "bad-response" -> "Keycloak's answer had no usable token";
            case "keys" -> "the realm keys could not be read";
            case "signature" -> "the token signature could not be verified";
            case "issuer" -> "the token comes from another issuer";
            case "clock" -> "the token times do not fit the clock";
            default -> "the canary could not check the token";
        };
    }
}
