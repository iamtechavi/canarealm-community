// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

public final class MetricsToken {

    public static final int MIN_LENGTH = 32;

    public static final int MAX_LENGTH = 512;

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9._~+/=-]+");

    private final byte[] digest;

    private MetricsToken(byte[] digest) {
        this.digest = digest;
    }

    public static MetricsToken of(String token) {
        String value = token == null ? "" : token.strip();
        if (value.isEmpty()) {
            throw new InvalidMetricsConfigurationException("canarealm.metrics.token must be set when metrics are enabled"
                    + " (CANAREALM_METRICS_TOKEN)");
        }
        if (value.length() < MIN_LENGTH || value.length() > MAX_LENGTH || !FORMAT.matcher(value).matches()) {
            throw new InvalidMetricsConfigurationException("canarealm.metrics.token must be " + MIN_LENGTH + " to "
                    + MAX_LENGTH + " characters of letters, digits and . _ ~ + / = -");
        }
        return new MetricsToken(sha256(value));
    }

    public boolean matches(String presented) {
        return MessageDigest.isEqual(sha256(presented == null ? "" : presented), digest);
    }

    @Override
    public String toString() {
        return "MetricsToken[******]";
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing in this JDK", e);
        }
    }
}
