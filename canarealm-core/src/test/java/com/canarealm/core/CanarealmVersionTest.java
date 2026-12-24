// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CanarealmVersionTest {

    @Test
    void versionComesFromTheGeneratedResourceAndMatchesTheBuildVersion() {
        String expected = System.getProperty("canarealm.expected-version");

        assertThat(expected).as("system property canarealm.expected-version").isNotBlank();
        assertThat(CanarealmVersion.version())
                .isNotEqualTo(CanarealmVersion.UNKNOWN_VERSION)
                .isEqualTo(expected);
    }

    @Test
    void displayNameCombinesProductNameAndVersion() {
        assertThat(CanarealmVersion.displayName()).isEqualTo("Canarealm " + CanarealmVersion.version());
    }
}
