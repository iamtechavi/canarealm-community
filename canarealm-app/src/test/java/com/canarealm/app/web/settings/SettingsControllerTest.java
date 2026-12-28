// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Rule;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettingsControllerTest {

    @Test
    void theSettingsPageNamesExactlyTheFreeRules() {
        assertThat(SettingsController.FREE_RULES.stream().map(Map.Entry::getKey).toList())
                .isEqualTo(FreeRules.all().stream().map(Rule::id).toList());
    }

    @Test
    void theKeycloakClockOffsetIsRoundedDownToAReadableUnit() {
        assertThat(SettingsController.rounded(Duration.ofSeconds(61))).isEqualTo(Duration.ofMinutes(1));
        assertThat(SettingsController.rounded(Duration.ofSeconds(659))).isEqualTo(Duration.ofMinutes(10));
        assertThat(SettingsController.rounded(Duration.ofMinutes(150))).isEqualTo(Duration.ofHours(2));
        assertThat(SettingsController.rounded(Duration.ofHours(80))).isEqualTo(Duration.ofDays(3));
    }
}
