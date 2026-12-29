// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.canarealm.app.realms.RealmAllowance;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmState;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class FirstRealmTest {

    private static final KeycloakTarget SHOP = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", "reader-secret-for-first-realm"),
            new ClientCredentials("canarealm-canary", ""), Duration.ofMinutes(5), "master", List.of());
    private static final RealmWatch PRIMARY = new RealmWatch("shop", SHOP, null, null, null);

    private final AtomicInteger asked = new AtomicInteger();
    private final RealmStates states = new RealmStates(SHOP);

    private FirstRealm realms(RealmSettings settings, Optional<String> answer) {
        RealmAllowance allowance = () -> {
            asked.incrementAndGet();
            return answer;
        };
        return new FirstRealm(settings, PRIMARY, allowance, states);
    }

    private static RealmSettings listed(String... more) {
        return RealmSettings.of("shop", List.of(more), false, List.of("master"), 50);
    }

    @Test
    void oneRealmNeverAsksTheAllowance(CapturedOutput output) {
        FirstRealm realms = realms(listed(), Optional.of("needs a license"));

        assertThat(realms.watched()).containsExactly("shop");
        assertThat(realms.multi()).isFalse();
        assertThat(realms.refusal()).isEmpty();
        assertThat(realms.primary()).isEqualTo("shop");
        assertThat(realms.primaryTarget()).isSameAs(SHOP);
        assertThat(realms.watch("shop")).containsSame(PRIMARY);
        assertThat(realms.watch("partners")).isEmpty();
        assertThat(realms.watch(null)).isEmpty();
        assertThat(realms.notWatchedConfigured()).isEmpty();
        assertThat(realms.lost()).isEmpty();
        assertThat(realms.listingError()).isEmpty();
        assertThat(realms.findsUngranted()).isTrue();
        assertThat(asked).hasValue(0);
        assertThat(output).doesNotContain("Canarealm watches only realm");
    }

    @Test
    void moreRealmsWarnOnceWithTheReasonOfTheAllowance(CapturedOutput output) {
        FirstRealm realms = realms(listed("partners", "hr"),
                Optional.of("watching more than one realm needs a Canarealm Pro license"));

        assertThat(realms.watched()).containsExactly("shop");
        assertThat(realms.watched()).containsExactly("shop");
        assertThat(realms.refusal()).contains("watching more than one realm needs a Canarealm Pro license");
        assertThat(realms.notWatchedConfigured()).containsExactly("partners", "hr");
        assertThat(realms.watch("partners")).isEmpty();
        assertThat(asked).hasValue(1);
        assertThat(output).containsOnlyOnce("More realms are configured (canarealm.keycloak.realms: partners, hr), but"
                + " watching more than one realm needs a Canarealm Pro license; Canarealm watches only realm 'shop'."
                + " The history of the other realms is kept");
    }

    @Test
    void anAllowanceThatSaysYesStillWatchesOneRealm(CapturedOutput output) {
        FirstRealm realms = realms(RealmSettings.of("shop", List.of("partners"), true, List.of("master"), 50),
                Optional.empty());

        assertThat(realms.watched()).containsExactly("shop");
        assertThat(realms.multi()).isFalse();
        assertThat(realms.watch("partners")).isEmpty();
        assertThat(realms.refusal()).contains(RealmAllowance.NOT_IN_THIS_BUILD);
        assertThat(output).containsOnlyOnce("More realms are configured (canarealm.keycloak.realms: partners) and"
                + " canarealm.keycloak.all-realms is true, but this build has no Pro module, so it watches one realm;"
                + " Canarealm watches only realm 'shop'. The history of the other realms is kept");
    }

    @Test
    void theEntriesNameTheFirstRealmAndTheListedRealmsThatNeedPro() {
        FirstRealm realms = realms(listed("partners", "hr"), Optional.of("needs a license"));

        assertThat(realms.entries()).extracting(WatchedRealms.Entry::name, WatchedRealms.Entry::watched,
                WatchedRealms.Entry::how, WatchedRealms.Entry::notWatched).containsExactly(
                        tuple("shop", true, WatchedRealms.How.FIRST, null),
                        tuple("partners", false, WatchedRealms.How.LISTED, "needs Canarealm Pro"),
                        tuple("hr", false, WatchedRealms.How.LISTED, "needs Canarealm Pro"));
        assertThat(realms.entries()).allSatisfy(entry -> assertThat(entry.state().access())
                .isEqualTo(RealmState.Access.NOT_CHECKED));
        assertThat(realms(RealmSettings.of("shop", List.of(), true, List.of("master"), 50), Optional.empty()).entries())
                .extracting(WatchedRealms.Entry::name).containsExactly("shop");
    }

    @Test
    void theStartupNotesSayWhatTheSettingsDoNotChange(CapturedOutput output) {
        realms(RealmSettings.of("shop", List.of("partners", "shop", "partners"), false, List.of("staff"), 50),
                Optional.empty()).startupLog();

        assertThat(output).contains("Realms 'shop', 'partners' listed more than once; each realm is watched once")
                .contains("canarealm.keycloak.exclude-realms has no effect without canarealm.keycloak.all-realms=true")
                .containsOnlyOnce("Canarealm watches only realm 'shop'")
                .doesNotContain("Canarealm watches 2 realms")
                .doesNotContain("reader client is in realm");
    }
}
