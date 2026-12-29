// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.check.RealmWatch;
import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

class RealmsHealthIndicatorTest {

    private static final KeycloakTarget SHOP = new KeycloakTarget(URI.create("https://sso.example.com"), "shop",
            new ClientCredentials("canarealm-reader", "reader-secret-for-health"),
            new ClientCredentials("canarealm-canary", ""), Duration.ofMinutes(5), "master", List.of());

    @Test
    void canarealmStaysUpWhileARealmCannotBeReadAndTheDetailsHoldNoSecretOrUrl() {
        RealmStates states = new RealmStates(SHOP);
        WatchedRealms realms = twoRealms(states);
        Instant at = Instant.parse("2026-12-28T10:00:00Z");
        states.checked("shop", new CheckResult(CheckOutcome.UNCHANGED, 1L, at, at, 1L, 1L, null, "h", null, null));
        try {
            states.tracking("partners", () -> {
                throw new KeycloakAccessDeniedException(AdminRequest.of("clients"));
            }).collect();
        } catch (KeycloakAccessDeniedException expected) {
            states.checked("partners", new CheckResult(CheckOutcome.FAILED, 2L, at, at, null, null, null, null,
                    "denied reader-secret-for-health", null));
        }

        Health health = new RealmsHealthIndicator(realms).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("watched", 2).containsEntry("cannotCheck", 1);
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> details = (Map<String, Map<String, Object>>) health.getDetails().get("realms");
        assertThat(details.get("shop")).containsEntry("access", "not-checked").containsEntry("outcome", "unchanged")
                .containsEntry("failedInARow", 0);
        assertThat(details.get("partners")).containsEntry("access", "cannot-read").containsEntry("outcome", "failed")
                .containsEntry("failedInARow", 1);
        assertThat(health.toString()).doesNotContain("reader-secret-for-health").doesNotContain("sso.example.com");
    }

    private static WatchedRealms twoRealms(RealmStates states) {
        RealmSettings settings = RealmSettings.of("shop", List.of("partners"), false, List.of(), 50);
        return new WatchedRealms() {

            @Override
            public RealmSettings settings() {
                return settings;
            }

            @Override
            public KeycloakTarget primaryTarget() {
                return SHOP;
            }

            @Override
            public RealmStates states() {
                return states;
            }

            @Override
            public List<String> watched() {
                return settings.listed();
            }

            @Override
            public Optional<RealmWatch> watch(String realm) {
                return Optional.empty();
            }

            @Override
            public Optional<String> refusal() {
                return Optional.empty();
            }

            @Override
            public List<Entry> entries() {
                return List.of();
            }

            @Override
            public void startupLog() {
            }
        };
    }
}
