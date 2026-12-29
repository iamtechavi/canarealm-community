// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.realms.RealmStates;
import com.canarealm.app.storage.H2TestDatabase;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotSource;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class FirstRealmChecksTest {

    private static final String SECRET = "reader-secret-for-first-realm-checks";
    private static final KeycloakTarget SHOP = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", SECRET), new ClientCredentials("canarealm-canary", ""),
            Duration.ofMinutes(5));

    private final H2TestDatabase database = new H2TestDatabase();
    private final RealmStates states = new RealmStates(SHOP);

    @AfterEach
    void close() {
        database.close();
    }

    private static SnapshotSource realm() {
        return () -> CanonicalJson.parse("{\"realm\": {\"realm\": \"shop\", \"accessTokenLifespan\": 300},"
                + " \"clients\": [], \"clientScopes\": [], \"defaultClientScopes\": [], \"optionalClientScopes\": [],"
                + " \"roles\": [], \"notVisible\": []}");
    }

    private RealmWatch watch(SnapshotSource source) {
        SnapshotRecorder recorder = new SnapshotRecorder(SHOP, states.tracking("shop", source),
                new RealmNormalizer(new SecretMasker(List.of(SECRET))), database.store(), Clock.systemUTC());
        return new RealmWatch("shop", SHOP, null, null, new CheckRunner(recorder, SHOP, () -> List.of(states::checked)));
    }

    private int snapshots() {
        return database.jdbc().sql("SELECT COUNT(*) FROM snapshot").query(Integer.class).single();
    }

    @Test
    void theRoundChecksTheFirstRealmAndSurvivesARunnerThatFails(CapturedOutput output) {
        FirstRealmChecks checks = new FirstRealmChecks(watch(realm()));

        assertThat(checks.runRound()).isTrue();
        checks.run();

        assertThat(snapshots()).isEqualTo(1);
        assertThat(states.state("shop").outcome()).isEqualTo("unchanged");
        assertThat(output).contains("Check 1 of realm 'shop': changed, first snapshot")
                .contains("Check 2 of realm 'shop': unchanged");

        CheckRunner failing = new CheckRunner(null, SHOP) {
            @Override
            public void run() {
                throw new IllegalStateException("broken");
            }
        };
        FirstRealmChecks broken = new FirstRealmChecks(new RealmWatch("shop", SHOP, null, null, failing));
        assertThat(broken.runRound()).isTrue();
        assertThat(output).contains("Check of realm 'shop' failed unexpectedly (java.lang.IllegalStateException)");
    }

    @Test
    void anOverlappingRoundIsSkippedWithTheOneRealmLine(CapturedOutput output) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        SnapshotSource held = () -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return realm().collect();
        };
        FirstRealmChecks checks = new FirstRealmChecks(watch(held));
        Thread first = Thread.ofVirtual().start(checks::runRound);
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(checks.runRound()).isFalse();
        release.countDown();
        first.join(10_000);

        assertThat(output).contains("Check of realm 'shop' skipped: the previous check is still running")
                .doesNotContain("Round of checks skipped");
        assertThat(snapshots()).isEqualTo(1);
    }

    @Test
    void checksOnDemandGoOnlyToTheFirstRealm() {
        FirstRealmChecks checks = new FirstRealmChecks(watch(realm()));

        assertThat(checks.checkNow("partners")).isFalse();
        assertThat(checks.checkNow(null)).isFalse();
        assertThat(checks.afterWrite("partners", () -> "written")).isEmpty();
        assertThat(snapshots()).isZero();
        assertThat(checks.checkNow("shop")).isTrue();
        assertThat(checks.afterWrite("shop", () -> "written")).map(CheckRunner.AfterWrite::value).contains("written");
        assertThat(snapshots()).isEqualTo(1);
    }
}
