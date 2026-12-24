// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CanonicalLayoutTest {

    @Test
    void setLikeArraysAreKnownByTheirPath() {
        assertThat(CanonicalLayout.isSet(List.of("clientScopes", "roles", "scopeMappings", "realm"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("clientScopes", "roles", "scopeMappings", "client", "shop-api"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("clients", "shop-web", "redirectUris"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("clients", "shop-web", "registeredNodes"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("realmDefaultClientScopes", "default"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("realm", "enabledEventTypes"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("components", "UserStorageProvider", "corp-ldap", "config", "x"))).isTrue();
        assertThat(CanonicalLayout.isSet(List.of("notVisible"))).isTrue();
    }

    @Test
    void everyOtherArrayKeepsItsOrder() {
        assertThat(CanonicalLayout.isSet(List.of("authenticationFlows", "browser", "executions"))).isFalse();
        assertThat(CanonicalLayout.isSet(List.of("realm", "otpSupportedApplications"))).isFalse();
        assertThat(CanonicalLayout.isSet(List.of("roles", "customer", "attributes", "tier"))).isFalse();
        assertThat(CanonicalLayout.isSet(List.of("clients", "shop-web", "redirectUris", "0"))).isFalse();
    }

    @Test
    void pointersEscapeSlashesAndTildes() {
        List<String> path = List.of("clients", "a/b~c", "redirectUris");

        assertThat(CanonicalPath.pointer(path)).isEqualTo("/clients/a~1b~0c/redirectUris");
        assertThat(CanonicalPath.segments(CanonicalPath.pointer(path))).isEqualTo(path);
        assertThat(CanonicalPath.segments("")).isEmpty();
        assertThatThrownBy(() -> CanonicalPath.segments("clients")).isInstanceOf(IllegalArgumentException.class);
        assertThat(CanonicalPath.at(Json.json("{'a': [{'b': 1}]}"), List.of("a", "0", "b")).asInt()).isEqualTo(1);
        assertThat(CanonicalPath.at(Json.json("{'a': [1]}"), List.of("a", "x")).isMissingNode()).isTrue();
        assertThat(CanonicalPath.isIndex("12")).isTrue();
        assertThat(CanonicalPath.isIndex("1a")).isFalse();
    }
}
