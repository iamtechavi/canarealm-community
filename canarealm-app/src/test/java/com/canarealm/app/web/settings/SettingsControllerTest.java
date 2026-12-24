// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.settings;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Rule;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettingsControllerTest {

    @Test
    void theSettingsPageNamesExactlyTheFreeRules() {
        assertThat(SettingsController.FREE_RULES.stream().map(Map.Entry::getKey).toList())
                .isEqualTo(FreeRules.all().stream().map(Rule::id).toList());
    }
}
