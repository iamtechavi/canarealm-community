// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class SecretRedactor {

    public static final int MAX_LENGTH = 2000;

    private static final String REDACTED = "******";

    private static final Pattern SECRET_PARAMETER = Pattern.compile(
            "(?i)((?:client_secret|password|access_token|refresh_token)\"?\\s*[=:]\\s*\"?)[^&\\s\",}]+");

    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+");

    private static final Pattern BOT_TOKEN = Pattern.compile("\\d{3,}(?::|%3[Aa])[A-Za-z0-9_-]{20,}");

    private static final Pattern WEBHOOK_PATH = Pattern.compile("(/services/)[A-Za-z0-9_/-]+");

    private final List<String> knownSecrets;

    public SecretRedactor(Collection<String> knownSecrets) {
        this.knownSecrets = knownSecrets.stream()
                .filter(Objects::nonNull)
                .filter(secret -> !secret.isBlank())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }

    public String redact(String text) {
        if (text == null) {
            return null;
        }
        String result = text;
        for (String secret : knownSecrets) {
            result = result.replace(secret, REDACTED);
        }
        result = SECRET_PARAMETER.matcher(result).replaceAll("$1" + REDACTED);
        result = BEARER_TOKEN.matcher(result).replaceAll("$1" + REDACTED);
        result = BOT_TOKEN.matcher(result).replaceAll(REDACTED);
        result = WEBHOOK_PATH.matcher(result).replaceAll("$1" + REDACTED);
        if (result.length() > MAX_LENGTH) {
            result = result.substring(0, MAX_LENGTH - 3) + "...";
        }
        return result;
    }
}
