// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RealmSettingsTest {

    @Test
    void oneRealmIsTheSingleRealmOfToday() {
        RealmSettings settings = RealmSettings.of("shop", List.of(), false, List.of("master"), 50);

        assertThat(settings.primary()).isEqualTo("shop");
        assertThat(settings.listed()).containsExactly("shop");
        assertThat(settings.several()).isFalse();
        assertThat(settings.more()).isEmpty();
    }

    @Test
    void theRealmComesFirstThenTheListInItsOrderWithoutDuplicates() {
        RealmSettings settings = RealmSettings.of("shop", List.of("partners", "shop", "hr", "partners"), false,
                List.of("master"), 50);

        assertThat(settings.primary()).isEqualTo("shop");
        assertThat(settings.listed()).containsExactly("shop", "partners", "hr");
        assertThat(settings.duplicates()).containsExactly("shop", "partners");
        assertThat(settings.more()).containsExactly("partners", "hr");
        assertThat(settings.several()).isTrue();
    }

    @Test
    void withoutARealmTheFirstListedRealmIsTheFirstRealm() {
        RealmSettings settings = RealmSettings.of("", List.of("partners", "hr"), false, List.of(), 50);

        assertThat(settings.primary()).isEqualTo("partners");
        assertThat(settings.listed()).containsExactly("partners", "hr");
    }

    @Test
    void allRealmsAloneMeansSeveralRealms() {
        assertThat(RealmSettings.of("shop", List.of(), true, List.of("master"), 50).several()).isTrue();
    }

    @Test
    void anEmptyValueFromAnEnvironmentVariableIsNoRealm() {
        assertThat(RealmSettings.of("shop", List.of(""), false, List.of(), 50).listed()).containsExactly("shop");
    }

    @Test
    void wrongValuesAreRefusedWithTheSettingName() {
        assertThatIllegalArgumentException().isThrownBy(() -> RealmSettings.of("", List.of(), true, List.of(), 50))
                .withMessage("no realm to watch: set canarealm.keycloak.realm (CANAREALM_KEYCLOAK_REALM) to the name of"
                        + " the realm, for example shop");
        assertThatIllegalArgumentException().isThrownBy(() -> RealmSettings.of("shop ", List.of(), false, List.of(), 50))
                .withMessage("canarealm.keycloak.realm must not start or end with whitespace: 'shop '");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> RealmSettings.of("shop", List.of("partners", " "), false, List.of(), 50))
                .withMessage("canarealm.keycloak.realms[1] must not be blank");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> RealmSettings.of("shop", Arrays.asList("partners", " hr"), false, List.of(), 50))
                .withMessage("canarealm.keycloak.realms[1] must not start or end with whitespace: ' hr'");
        assertThatIllegalArgumentException().isThrownBy(() -> RealmSettings.of("shop", List.of(), true, List.of(), 0))
                .withMessage("canarealm.keycloak.max-realms must be from 1 to 500, but was 0");
        assertThatIllegalArgumentException().isThrownBy(() -> RealmSettings.of("shop", List.of(), true, List.of(), 501))
                .withMessageContaining("from 1 to 500");
    }

    @Test
    void exclusionsAreTrimmedAndListedOnce() {
        RealmSettings settings = RealmSettings.of("shop", List.of(), true, List.of("master", "test-*", "*-old", " ",
                "master"), 50);

        assertThat(settings.exclude()).containsExactly("master", "test-*", "*-old");
        assertThat(RealmSettings.of("shop", List.of(), true, null, 50).exclude()).isEmpty();
    }
}
