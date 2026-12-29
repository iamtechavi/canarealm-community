// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.storage.H2TestDatabase;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotSource;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(OutputCaptureExtension.class)
class CheckRunnerTest {

    private static final String SECRET = "reader-secret-for-tests";
    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", SECRET),
            new ClientCredentials("canarealm-canary", "canary-secret-for-tests"),
            Duration.ofMinutes(5));
    private static final String REALM = """
            {"realm": {"realm": "shop", "accessTokenLifespan": 300}, "clients": [], "clientScopes": [],
             "defaultClientScopes": [], "optionalClientScopes": [], "roles": [], "notVisible": []}
            """;

    private final H2TestDatabase database = new H2TestDatabase();
    private final AtomicReference<SnapshotSource> source = new AtomicReference<>(() -> CanonicalJson.parse(REALM));
    private final CheckRunner runner = new CheckRunner(new SnapshotRecorder(TARGET, () -> source.get().collect(),
            new RealmNormalizer(new SecretMasker(List.of(SECRET))), database.store(), Clock.systemUTC()), TARGET);

    @AfterEach
    void close() {
        database.close();
    }

    @Test
    void logsOneLinePerCheck(CapturedOutput output) {
        runner.run();
        runner.run();
        source.set(() -> {
            throw new KeycloakApiException("Keycloak is not reachable at http://localhost:8180 (ConnectException)"
                    + " client_secret=" + SECRET);
        });
        runner.run();

        List<String> lines = output.getOut().lines().filter(line -> line.contains("of realm 'shop'")).toList();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).contains("INFO").containsPattern("Check 1 of realm 'shop': changed, first snapshot 1 \\(hash [0-9a-f]{12}\\), \\d+ ms");
        assertThat(lines.get(1)).contains("INFO").containsPattern("Check 2 of realm 'shop': unchanged, snapshot 1 \\(hash [0-9a-f]{12}\\), \\d+ ms");
        assertThat(lines.get(2)).contains("WARN")
                .contains("Check 3 of realm 'shop': failed, Keycloak is not reachable at http://localhost:8180")
                .doesNotContain(SECRET);
        assertThat(output.getAll()).doesNotContain(SECRET);
        assertThat(database.count("check_run")).isEqualTo(3);
        assertThat(database.count("snapshot")).isEqualTo(1);
    }

    @Test
    void aChangedRealmIsLoggedWithTheNewSnapshotAndTheChange(CapturedOutput output) {
        runner.run();
        source.set(() -> {
            JsonNode changed = CanonicalJson.parse(REALM);
            ((ObjectNode) changed.path("realm")).put("accessTokenLifespan", 600);
            return changed;
        });
        runner.run();

        assertThat(output.getOut()).containsPattern(
                "Check 2 of realm 'shop': changed, new snapshot 2 \\(hash [0-9a-f]{12}\\) after snapshot 1, change 1, \\d+ ms");
    }

    @Test
    void theAnalysisSummaryIsAddedToTheChangedLineAndAFailedAnalysisIsAWarning(CapturedOutput output) {
        AtomicReference<String> summary = new AtomicReference<>("2 change items, admin events read, problems opened 1, resolved 0");
        CheckRunner analysed = new CheckRunner(new SnapshotRecorder(TARGET, () -> source.get().collect(),
                new RealmNormalizer(new SecretMasker(List.of(SECRET))), database.store(), Clock.systemUTC(),
                change -> change.firstSnapshot() ? null : summary.get()), TARGET);
        analysed.run();
        source.set(() -> {
            JsonNode changed = CanonicalJson.parse(REALM);
            ((ObjectNode) changed.path("realm")).put("accessTokenLifespan", 600);
            return changed;
        });
        analysed.run();
        summary.set("analysis failed: the database is read-only");
        source.set(() -> CanonicalJson.parse(REALM));
        analysed.run();

        List<String> lines = output.getOut().lines().filter(line -> line.contains("of realm 'shop'")).toList();
        assertThat(lines.get(0)).containsPattern("Check 1 of realm 'shop': changed, first snapshot 1 \\(hash [0-9a-f]{12}\\), \\d+ ms$");
        assertThat(lines.get(1)).contains("INFO").containsPattern("Check 2 of realm 'shop': changed, new snapshot 2 \\(hash"
                + " [0-9a-f]{12}\\) after snapshot 1, change 1, \\d+ ms: 2 change items, admin events read, problems opened 1,"
                + " resolved 0$");
        assertThat(lines.get(2)).contains("WARN").endsWith("ms: analysis failed: the database is read-only");
    }

    @Test
    void stepsAfterACheckRunOnlyForScheduledChecksAndTheirFailuresStayContained(CapturedOutput output) {
        List<CheckResult> seen = new ArrayList<>();
        CheckRunner hooked = new CheckRunner(new SnapshotRecorder(TARGET, () -> source.get().collect(),
                new RealmNormalizer(new SecretMasker(List.of(SECRET))), database.store(), Clock.systemUTC()), TARGET,
                () -> List.of((realm, result) -> seen.add(result), (realm, result) -> {
                    throw new IllegalStateException("boom");
                }));

        hooked.run();
        hooked.checkNow();
        hooked.run();

        assertThat(seen).extracting(CheckResult::checkRunId).containsExactly(1L, 3L);
        assertThat(output).contains("A step after check 1 of realm 'shop' failed unexpectedly (java.lang.IllegalStateException)")
                .contains("Check 2 of realm 'shop': unchanged");
    }

    @Test
    void writesRunWhileOtherChecksWaitAndAreFollowedByACheckAndTheStepsAfterIt() {
        List<CheckResult> seen = new ArrayList<>();
        SnapshotRecorder recorder = new SnapshotRecorder(TARGET, () -> source.get().collect(),
                new RealmNormalizer(new SecretMasker(List.of(SECRET))), database.store(), Clock.systemUTC());
        CheckRunner hooked = new CheckRunner(recorder, TARGET, () -> List.of((realm, result) -> seen.add(result)));
        hooked.run();

        Optional<CheckRunner.AfterWrite<String>> written = hooked.afterWrite(() -> {
            assertThat(recorder.check(Duration.ZERO)).isPresent();
            source.set(() -> CanonicalJson.parse(REALM.replace("300", "600")));
            return "written";
        });

        assertThat(written).hasValueSatisfying(result -> {
            assertThat(result.value()).isEqualTo("written");
            assertThat(result.check().outcome()).isEqualTo(CheckOutcome.CHANGED);
            assertThat(result.check().changeId()).isEqualTo(1L);
        });
        assertThat(seen).extracting(CheckResult::checkRunId).containsExactly(1L, 3L);
    }
}
