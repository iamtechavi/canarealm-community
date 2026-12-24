// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.lab;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

class LabSamplesTest {

    static Stream<Arguments> measuredLabSnapshots() {
        return Stream.of(
                Arguments.of("pristine", LabSamples.PRISTINE_HASH, (Supplier<JsonNode>) LabSamples::pristine),
                Arguments.of("break-tokens", LabSamples.INCIDENT_HASH, (Supplier<JsonNode>) LabSamples::incident),
                Arguments.of("client default scope removed", "35348e176a7d",
                        (Supplier<JsonNode>) LabSamples::clientDefaultScopeRemoved),
                Arguments.of("realm default scope removed", "0be629feccf8",
                        (Supplier<JsonNode>) LabSamples::realmDefaultScopeRemoved),
                Arguments.of("default scope moved to optional", "3f0d6f54a373",
                        (Supplier<JsonNode>) LabSamples::clientScopeMovedToOptional),
                Arguments.of("roles mapper deleted", "83c35c6222d0", (Supplier<JsonNode>) LabSamples::rolesMapperDeleted),
                Arguments.of("roles mapper changed", "43f113ab4a75", (Supplier<JsonNode>) LabSamples::rolesMapperChanged),
                Arguments.of("client mapper saved unchanged", "a49092f29ba8",
                        (Supplier<JsonNode>) LabSamples::clientMapperSavedUnchanged),
                Arguments.of("wildcard redirect URIs", "f03f44aeda40", (Supplier<JsonNode>) LabSamples::wildcardRedirects),
                Arguments.of("client created", "95e9bb57b47e", (Supplier<JsonNode>) LabSamples::clientCreated),
                Arguments.of("client role mapped", "9776501b90ac", (Supplier<JsonNode>) LabSamples::clientRoleMapped),
                Arguments.of("brute force on", "2acf708923d1", (Supplier<JsonNode>) LabSamples::bruteForceOn),
                Arguments.of("identity providers hidden", "80317a8dee65",
                        (Supplier<JsonNode>) LabSamples::identityProvidersHidden));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("measuredLabSnapshots")
    void theDerivedFixturesHaveTheHashesMeasuredInTheLab(String step, String hash, Supplier<JsonNode> document) {
        assertThat(LabSamples.shortHash(document.get())).isEqualTo(hash);
    }
}
