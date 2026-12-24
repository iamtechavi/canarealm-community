// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecretRedactorTest {

    private final SecretRedactor redactor = new SecretRedactor(List.of("reader-secret-1", "reader-secret-1-longer"));

    @Test
    void replacesConfiguredSecretsLongestFirst() {
        assertThat(redactor.redact("got reader-secret-1-longer and reader-secret-1"))
                .isEqualTo("got ****** and ******");
    }

    @Test
    void replacesSecretParametersAndBearerTokens() {
        assertThat(redactor.redact("body client_secret=abc&grant_type=x, {\"password\": \"hunter2\"}, Bearer eyJ.abc.def"))
                .isEqualTo("body client_secret=******&grant_type=x, {\"password\": \"******\"}, Bearer ******");
    }

    @Test
    void truncatesLongMessages() {
        String redacted = redactor.redact("x".repeat(5000));

        assertThat(redacted).hasSize(SecretRedactor.MAX_LENGTH).endsWith("...");
    }

    @Test
    void keepsNull() {
        assertThat(redactor.redact(null)).isNull();
    }

    @Test
    void replacesChatBotTokensAndWebhookPaths() {
        assertThat(redactor.redact("POST https://api.telegram.org/bot123456789:AAH-abcdefghijklmnopqrstuvwxyz012/sendMessage"))
                .isEqualTo("POST https://api.telegram.org/bot******/sendMessage");
        assertThat(redactor.redact("bot123456789%3AAAH-abcdefghijklmnopqrstuvwxyz012")).isEqualTo("bot******");
        assertThat(redactor.redact("https://hooks.slack.com/services/T0001/B0002/abcdefXYZ failed"))
                .isEqualTo("https://hooks.slack.com/services/****** failed");
        assertThat(redactor.redact("at 2026-12-21 06:32:44 UTC, change 12")).isEqualTo("at 2026-12-21 06:32:44 UTC, change 12");
    }

    @Test
    void anEmptyOrBlankConfiguredSecretIsNoSecret() {
        SecretRedactor withoutCanarySecret = new SecretRedactor(Arrays.asList("reader-secret-1", "", " ", null));

        assertThat(withoutCanarySecret.redact("login of canary client 'canarealm-canary' failed with reader-secret-1"))
                .isEqualTo("login of canary client 'canarealm-canary' failed with ******");
        assertThat(withoutCanarySecret.redact("")).isEmpty();
        assertThat(withoutCanarySecret.redact("a b")).isEqualTo("a b");
    }
}
