// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.edition;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.check.CheckRunner;
import com.canarealm.app.check.FirstRealm;
import com.canarealm.app.check.FirstRealmChecks;
import com.canarealm.app.check.RealmChecks;
import com.canarealm.app.check.RealmWatch;
import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.config.KeycloakProperties;
import com.canarealm.app.realms.RealmAllowance;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import com.canarealm.core.config.KeycloakTarget;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(OutputCaptureExtension.class)
class EditionAutoConfigurationTest {

    private static final KeycloakProperties PROPERTIES = new KeycloakProperties(URI.create("http://localhost:8180"),
            "shop", List.of("partners"), false, List.of("master"), 50,
            new KeycloakProperties.Client("canarealm-reader", "reader-secret-for-edition-test"),
            new KeycloakProperties.CanaryClient("canarealm-canary", ""), Duration.ofMinutes(5));
    private static final KeycloakTarget TARGET = PROPERTIES.toTarget();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EditionAutoConfiguration.class));

    private final ApplicationContextRunner realms = runner
            .withBean(KeycloakProperties.class, () -> PROPERTIES)
            .withBean(RealmStates.class, () -> new RealmStates(TARGET))
            .withBean(RealmWatch.class, () -> new RealmWatch("shop", TARGET, null, null, new CheckRunner(null, TARGET)));

    @Test
    void withoutAnotherStatusTheBuildSaysThatItHasNoProModule() {
        runner.run(context -> {
            ProStatus pro = context.getBean(ProStatusSource.class).current();
            assertThat(pro.installed()).isFalse();
            assertThat(pro.features()).isEmpty();
            assertThat(pro.anyOn()).isFalse();
            assertThat(pro.notice().present()).isFalse();
            assertThat(pro.licensedTo()).isEmpty();
            assertThat(pro.details()).isEmpty();
            assertThat(pro.license()).isEqualTo("Not in this build: the Pro features come with the official image");
            assertThat(pro.offBadge()).isEqualTo("Not in this build");
            assertThat(pro.offReason()).contains("official Canarealm image");
        });
    }

    @Test
    void aStatusFromAnExtensionModuleReplacesTheDefault() {
        runner.withUserConfiguration(InstalledStatus.class).run(context -> {
            assertThat(context.getBeansOfType(ProStatusSource.class)).hasSize(1);
            ProStatus pro = context.getBean(ProStatusSource.class).current();
            assertThat(pro.installed()).isTrue();
            assertThat(pro.on(ProStatus.TOKEN_CANARY)).isTrue();
            assertThat(pro.on(ProStatus.CHAT_ALERTS)).isFalse();
            assertThat(pro.offBadge()).isEqualTo("Pro feature");
            assertThat(pro.offReason()).isEqualTo("Needs a Canarealm Pro license.");
        });
    }

    @Test
    void switchesOfMissingFeaturesAreNamedOnceAtStartup(CapturedOutput output) {
        MockEnvironment environment = new MockEnvironment().withProperty("canarealm.alerts.telegram.enabled", "true")
                .withProperty("canarealm.ui.oidc.enabled", "true");

        EditionAutoConfiguration.logStartup(ProStatus.notInThisBuild(), environment);

        assertThat(output).contains("Canarealm Pro features are not part of this build: no Pro module is present")
                .contains("canarealm.alerts.telegram.enabled is true, but this build has no Pro module, so the setting"
                        + " has no effect")
                .contains("canarealm.ui.oidc.enabled is true, but this build has no Pro module")
                .doesNotContain("canarealm.alerts.slack.enabled is true")
                .doesNotContain("writer account");

        EditionAutoConfiguration.logStartup(ProStatus.notInThisBuild(), new MockEnvironment()
                .withProperty("canarealm.undo.writer.client-id", "canarealm-writer")
                .withProperty("canarealm.undo.writer.client-secret", "writer-secret-for-edition-test"));
        assertThat(output).contains("canarealm.undo.writer.client-id is set, but this build has no Pro module, so"
                + " Canarealm never uses the writer account").doesNotContain("writer-secret-for-edition-test");
    }

    @Test
    void aNoticeHasAKnownLevelAndTheOffReasonHasADefault() {
        ProStatus status = new ProStatus(true, "x", "Licensed to A", new ProStatus.Notice("loud", "Renew"), "", List.of(),
                List.of(new ProStatus.Detail("Plan", "Pro", null)));

        assertThat(status.notice().level()).isEqualTo("warning");
        assertThat(new ProStatus.Notice("danger", "x").level()).isEqualTo("danger");
        assertThat(status.offReason()).isEqualTo("Needs a Canarealm Pro license.");
        assertThat(status.details()).hasSize(1);
        assertThat(ProStatus.Notice.none().present()).isFalse();
    }

    @Test
    void anInstalledProModuleLogsItsOwnStatus(CapturedOutput output) {
        EditionAutoConfiguration.logStartup(new InstalledStatus().proStatusSource().current(),
                new MockEnvironment().withProperty("canarealm.alerts.slack.enabled", "true"));

        assertThat(output).doesNotContain("not part of this build").doesNotContain("has no Pro module");
    }

    @Test
    void withTheFirstRealmTheDefaultsWatchThatRealmOnly() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(WatchedRealms.class)
                .doesNotHaveBean(RealmChecks.class));
        realms.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(WatchedRealms.class)).isInstanceOf(FirstRealm.class);
            assertThat(context.getBean(RealmChecks.class)).isInstanceOf(FirstRealmChecks.class);
            assertThat(context).hasBean("watchedRealms").hasBean("realmChecks");
            WatchedRealms watched = context.getBean(WatchedRealms.class);
            assertThat(watched.watched()).containsExactly("shop");
            assertThat(watched.refusal()).contains(RealmAllowance.NOT_IN_THIS_BUILD);
            assertThat(context.getBean(RealmChecks.class).checkNow("partners")).isFalse();
        });
    }

    @Test
    void theBeansOfAnExtensionModuleReplaceTheDefaults() {
        realms.withUserConfiguration(ModuleRealms.class).run(context -> {
            assertThat(context.getBeansOfType(WatchedRealms.class)).hasSize(1);
            assertThat(context.getBeansOfType(RealmChecks.class)).hasSize(1);
            assertThat(context.getBean(WatchedRealms.class)).isNotInstanceOf(FirstRealm.class);
            assertThat(context.getBean(RealmChecks.class)).isNotInstanceOf(FirstRealmChecks.class);
            assertThat(context.getBean(WatchedRealms.class).watched()).containsExactly("shop", "partners");
        });
    }

    @Test
    void anAllowanceThatSaysYesChangesNothingWithoutAnExtensionModule() {
        realms.withBean(RealmAllowance.class, () -> Optional::empty).run(context -> {
            assertThat(context.getBean(RealmAllowance.class).refused()).isEmpty();
            WatchedRealms watched = context.getBean(WatchedRealms.class);
            assertThat(watched).isInstanceOf(FirstRealm.class);
            assertThat(watched.watched()).containsExactly("shop");
            assertThat(watched.multi()).isFalse();
            assertThat(watched.watch("partners")).isEmpty();
            assertThat(watched.refusal()).contains(RealmAllowance.NOT_IN_THIS_BUILD);
            assertThat(context.getBean(RealmChecks.class)).isInstanceOf(FirstRealmChecks.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class ModuleRealms {

        @Bean
        WatchedRealms watchedRealms(RealmStates states) {
            RealmSettings settings = PROPERTIES.toRealmSettings();
            return new WatchedRealms() {

                @Override
                public RealmSettings settings() {
                    return settings;
                }

                @Override
                public KeycloakTarget primaryTarget() {
                    return TARGET;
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

        @Bean
        RealmChecks realmChecks() {
            return new RealmChecks() {

                @Override
                public boolean runRound() {
                    return true;
                }

                @Override
                public boolean checkNow(String realm) {
                    return true;
                }

                @Override
                public <T> Optional<CheckRunner.AfterWrite<T>> afterWrite(String realm, Supplier<T> writes) {
                    return Optional.empty();
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class InstalledStatus {

        @Bean
        ProStatusSource proStatusSource() {
            ProStatus status = new ProStatus(true, "Canarealm Pro license", List.of(
                    new ProStatus.Feature(ProStatus.TOKEN_CANARY, "token canary", true),
                    new ProStatus.Feature(ProStatus.CHAT_ALERTS, "Telegram, Slack, Teams and PagerDuty alerts", false)));
            return () -> status;
        }
    }
}
