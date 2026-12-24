// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class NoLabValuesTest {

    @Test
    void theApplicationResourcesHaveNoLabProfile() {
        assertThat(CanarealmApplication.class.getResource("/application.yml")).isNotNull();
        assertThat(CanarealmApplication.class.getResource("/application-local.yml")).isNull();
    }

    @Test
    void theTopicFilesHoldNoLabValues() throws IOException {
        for (String file : new String[] {"application.yml", "actuator.yml", "alerts.yml", "keycloak.yml", "logging.yml",
                "scheduler.yml", "storage.yml", "ui.yml"}) {
            URL resource = CanarealmApplication.class.getResource("/" + file);
            assertThat(resource).as(file).isNotNull();
            try (InputStream in = resource.openStream()) {
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(content).as(file).doesNotContain("{noop}", "-lab-secret", "-lab-password", "realm: shop",
                        "development:");
            }
        }
    }
}
