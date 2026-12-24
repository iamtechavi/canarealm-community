// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class AlertPropertiesTest {

    private static AlertProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("canarealm.alerts", AlertProperties.class);
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    @Test
    void mailIsOffByDefaultAndTheSenderHasSaneDefaults() {
        AlertProperties properties = bind(Map.of());

        assertThat(properties.mail().enabled()).isFalse();
        assertThat(properties.mail().to()).isEmpty();
        assertThat(properties.mail().subjectPrefix()).isEqualTo("[Canarealm]");
        assertThat(properties.sender().interval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.sender().retryPolicy().delayAfter(1)).contains(Duration.ofSeconds(30));
        assertThat(properties.sender().retryPolicy().maxAttempts()).isEqualTo(10);
        assertThat(properties.sender().batchSize()).isEqualTo(20);
    }

    @Test
    void recipientsCanBeACommaSeparatedEnvironmentValue() {
        Map<String, String> values = new HashMap<>();
        values.put("canarealm.alerts.mail.enabled", "true");
        values.put("canarealm.alerts.mail.from", "canarealm@example.com");
        values.put("canarealm.alerts.mail.to", "secops@example.com, oncall@example.com");

        AlertProperties properties = bind(values);

        assertThat(properties.mail().to()).containsExactly("secops@example.com", "oncall@example.com");
        assertThat(properties.mail().subject("DANGER x")).isEqualTo("[Canarealm] DANGER x");
        assertThat(properties.mail().toString()).doesNotContain("secops");
    }

    @Test
    void enabledMailNeedsValidAddresses() {
        Map<String, String> values = new HashMap<>();
        values.put("canarealm.alerts.mail.enabled", "true");
        assertThat(rootCause(catchThrowable(() -> bind(values)))).hasMessageContaining("canarealm.alerts.mail.from must be set");

        values.put("canarealm.alerts.mail.from", "canarealm@example.com");
        assertThat(rootCause(catchThrowable(() -> bind(values)))).hasMessageContaining("canarealm.alerts.mail.to must name");

        values.put("canarealm.alerts.mail.to", "not an address");
        assertThat(rootCause(catchThrowable(() -> bind(values))))
                .hasMessage("canarealm.alerts.mail.to contains an invalid e-mail address");
    }

    @Test
    void senderSettingsAreChecked() {
        assertThat(rootCause(catchThrowable(() -> bind(Map.of("canarealm.alerts.sender.max-retry", "PT1S")))))
                .hasMessageContaining("canarealm.alerts.sender: maxRetry must not be shorter than firstRetry");
        assertThat(rootCause(catchThrowable(() -> bind(Map.of("canarealm.alerts.sender.batch-size", "0")))))
                .hasMessageContaining("batch-size must be at least 1");
    }
}
