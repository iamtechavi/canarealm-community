// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.realms.RealmState.Access;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.IncompleteRealmReadException;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.canarealm.core.keycloak.RealmNotFoundException;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.SnapshotSource;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

@ExtendWith(OutputCaptureExtension.class)
class RealmStatesTest {

    private static final ClientCredentials READER = new ClientCredentials("canarealm-reader", "reader-secret");
    private static final ClientCredentials CANARY = new ClientCredentials("canarealm-canary", "");

    private static KeycloakTarget target(String readerRealm) {
        return new KeycloakTarget(URI.create("http://localhost:8180"), "shop", READER, CANARY, Duration.ofMinutes(5),
                readerRealm, List.of());
    }

    @Test
    void theAdviceNamesTheRolesForEachReaderModel() {
        assertThat(new RealmStates(target("master")).advice("partners")).isEqualTo("add the roles view-realm,"
                + " view-clients, view-events and view-identity-providers of client 'partners-realm' to the master realm"
                + " role 'canarealm-reader-realms' (or, without that role, give them to client 'canarealm-reader' of"
                + " realm master on its service account and in its dedicated scope; see docs/realms.md)");
        assertThat(new RealmStates(target(null)).advice("partners")).isEqualTo("give the service account of client"
                + " 'canarealm-reader' in realm partners the realm-management roles view-realm, view-clients, view-events"
                + " and view-identity-providers (see docs/reader-permissions.md)");
        assertThat(new RealmStates(target("shop-admins")).advice("partners")).startsWith("a client of realm shop-admins"
                + " can read only realm shop-admins; use a reader client in the master realm");
        assertThat(new RealmStates(target("master")).readerRealmOf("partners")).isEqualTo("master");
        assertThat(new RealmStates(target(null)).readerRealmOf("partners")).isEqualTo("partners");
        assertThat(new RealmStates(new KeycloakTarget(URI.create("http://localhost:8180"), "master", READER, CANARY,
                Duration.ofMinutes(5), "master", List.of())).readerRealmOf("shop")).isEqualTo("master");
    }

    @Test
    void aRealmThatCannotBeSetUpCountsAsFailedWithoutSecrets() {
        RealmStates states = new RealmStates(target("master"));

        states.unusable("odd", "cannot use reader-secret here");

        assertThat(states.state("odd").cannotCheck()).isTrue();
        assertThat(states.state("odd").detail()).doesNotContain("reader-secret");
    }

    @Test
    void failuresAreSortedIntoAccessStates() {
        AdminRequest root = AdminRequest.of();
        assertThat(RealmStates.classify(new KeycloakAccessDeniedException(root))).isEqualTo(Access.NO_ACCESS);
        assertThat(RealmStates.classify(new KeycloakApiException("cannot read", new KeycloakAccessDeniedException(root))))
                .isEqualTo(Access.NO_ACCESS);
        assertThat(RealmStates.classify(new IncompleteRealmReadException("only 5 fields"))).isEqualTo(Access.NO_ACCESS);
        assertThat(RealmStates.classify(new RealmNotFoundException("realm 'x' was not found"))).isEqualTo(Access.NOT_FOUND);
        assertThat(RealmStates.classify(new KeycloakApiException("Keycloak is not reachable"))).isEqualTo(Access.UNKNOWN);
    }

    @Test
    void theStateFollowsTheReadsAndTheWarningComesOncePerChange(CapturedOutput output) {
        RealmStates states = new RealmStates(target("master"));
        AtomicReference<SnapshotSource> source = new AtomicReference<>(() -> {
            throw new IncompleteRealmReadException("GET / returned only 5 fields: reader-secret");
        });
        SnapshotSource tracked = states.tracking("partners", () -> source.get().collect());

        assertThat(states.state("partners").access()).isEqualTo(Access.NOT_CHECKED);
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(tracked::collect).isInstanceOf(IncompleteRealmReadException.class);
        }
        assertThat(states.state("partners").access()).isEqualTo(Access.NO_ACCESS);
        assertThat(states.state("partners").detail()).doesNotContain("reader-secret").contains("only 5 fields");
        assertThat(output).containsOnlyOnce("Realm 'partners' at http://localhost:8180 cannot be read: add the roles"
                + " view-realm, view-clients, view-events and view-identity-providers of client 'partners-realm' to the"
                + " master realm role 'canarealm-reader-realms'");

        source.set(() -> CanonicalJson.parse("{\"realm\": {}, \"notVisible\": [\"identityProviders\"]}"));
        JsonNode read = tracked.collect();
        assertThat(read.path("realm").isObject()).isTrue();
        assertThat(states.state("partners").access()).isEqualTo(Access.READABLE);
        assertThat(states.state("partners").notVisible()).containsExactly("identityProviders");
        assertThat(output).contains("Realm 'partners' at http://localhost:8180 can be read now")
                .doesNotContain("can be read again");

        source.set(() -> {
            throw new IncompleteRealmReadException("GET / returned only 5 fields");
        });
        assertThatThrownBy(tracked::collect).isInstanceOf(IncompleteRealmReadException.class);
        source.set(() -> CanonicalJson.parse("{\"realm\": {}}"));
        tracked.collect();
        assertThat(output).contains("Realm 'partners' at http://localhost:8180 can be read again");
    }

    @Test
    void checksCountFailuresInARow() {
        RealmStates states = new RealmStates(target("master"));
        Instant at = Instant.parse("2026-12-28T10:00:00Z");
        CheckResult failed = new CheckResult(CheckOutcome.FAILED, 1L, at, at, null, null, null, null, "down", null);
        CheckResult fine = new CheckResult(CheckOutcome.UNCHANGED, 2L, at, at, 1L, 1L, null, "h", null, null);

        states.checked("shop", failed);
        states.checked("shop", failed);
        assertThat(states.state("shop").failedInARow()).isEqualTo(2);
        assertThat(states.state("shop").outcome()).isEqualTo("failed");
        assertThat(states.state("shop").cannotCheck()).isTrue();
        states.checked("shop", fine);
        assertThat(states.state("shop").failedInARow()).isZero();
        assertThat(states.state("shop").lastCheck()).isEqualTo(at);
        assertThat(states.state("shop").cannotCheck()).isFalse();
    }
}
