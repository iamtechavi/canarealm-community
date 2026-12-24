// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Masking {

    public static final String HIDDEN = "Set (hidden)";
    public static final String NOT_SET = "Not set";

    private static final String DOTS = "•••";
    private static final Pattern POSTGRES = Pattern.compile("jdbc:postgresql://(?:[^@/]*@)?([^/?#]+)(?:/([^?#;]*))?.*");

    private Masking() {
    }

    public static String secret(String value) {
        return value == null || value.isBlank() ? NOT_SET : HIDDEN;
    }

    public static String email(String address) {
        if (address == null || address.isBlank()) {
            return NOT_SET;
        }
        String value = address.strip();
        int at = value.lastIndexOf('@');
        if (at <= 0) {
            return DOTS;
        }
        return value.charAt(0) + DOTS + value.substring(at);
    }

    public static String chatId(String chatId) {
        if (chatId == null || chatId.isBlank()) {
            return NOT_SET;
        }
        String value = chatId.strip();
        if (value.startsWith("@")) {
            return value.length() <= 2 ? "@" + DOTS : "@" + value.charAt(1) + DOTS;
        }
        return DOTS + value.substring(Math.max(0, value.length() - 3));
    }

    public static String host(String url) {
        if (url == null || url.isBlank()) {
            return NOT_SET;
        }
        try {
            String host = URI.create(url.strip()).getHost();
            return host == null ? "(URL hidden)" : host + " (URL hidden)";
        } catch (IllegalArgumentException e) {
            return "(URL hidden)";
        }
    }

    public static Storage storage(String jdbcUrl, String dataDir) {
        String url = jdbcUrl == null ? "" : jdbcUrl.strip();
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("jdbc:h2:file:")) {
            return new Storage("H2 file", dataDir == null || dataDir.isBlank() ? "the data folder" : dataDir);
        }
        if (lower.startsWith("jdbc:h2:mem:")) {
            return new Storage("H2 in memory", "nothing is kept after a restart");
        }
        Matcher postgres = POSTGRES.matcher(url);
        if (postgres.matches()) {
            String database = postgres.group(2) == null ? "" : "/" + postgres.group(2);
            return new Storage("PostgreSQL", postgres.group(1) + database);
        }
        int colon = url.indexOf(':', 5);
        String kind = lower.startsWith("jdbc:") && colon > 5 ? url.substring(5, colon) : "unknown";
        return new Storage("Other database (" + kind + ")", "not shown");
    }

    public record Storage(String type, String location) {
    }
}
