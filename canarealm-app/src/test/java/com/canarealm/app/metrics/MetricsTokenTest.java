// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MetricsTokenTest {

    private static final String TOKEN = "Wq3-7tY_pL0~zR9+aB2/cD4=eF6.gH8kM1nP5sT";

    @Test
    void onlyTheSameTokenMatches() {
        MetricsToken token = MetricsToken.of(" " + TOKEN + " ");

        assertThat(token.matches(TOKEN)).isTrue();
        assertThat(token.matches(TOKEN + "x")).isFalse();
        assertThat(token.matches(TOKEN.substring(1))).isFalse();
        assertThat(token.matches("")).isFalse();
        assertThat(token.matches(null)).isFalse();
        assertThat(token.toString()).doesNotContain(TOKEN);
    }

    @Test
    void aMissingShortOrOddTokenIsRefusedWithoutItsValue() {
        assertThatThrownBy(() -> MetricsToken.of(null)).isInstanceOf(InvalidMetricsConfigurationException.class)
                .hasMessage("canarealm.metrics.token must be set when metrics are enabled (CANAREALM_METRICS_TOKEN)");
        assertThatThrownBy(() -> MetricsToken.of("short-token-value")).hasMessage("canarealm.metrics.token must be 32"
                + " to 512 characters of letters, digits and . _ ~ + / = -").hasMessageNotContaining("short-token-value");
        String spaced = "abcdefghijklmnop qrstuvwxyz0123456789";
        assertThatThrownBy(() -> MetricsToken.of(spaced)).hasMessageNotContaining(spaced);
        assertThatThrownBy(() -> MetricsToken.of("x".repeat(513))).isInstanceOf(InvalidMetricsConfigurationException.class);
        assertThat(MetricsToken.of("x".repeat(512)).matches("x".repeat(512))).isTrue();
    }

    @Test
    void thePropertiesHideTheToken() {
        assertThat(new MetricsProperties(true, TOKEN).toString()).doesNotContain(TOKEN).contains("******");
        assertThat(new MetricsProperties(false, "").toString()).isEqualTo("MetricsProperties[enabled=false, token=]");
    }
}
