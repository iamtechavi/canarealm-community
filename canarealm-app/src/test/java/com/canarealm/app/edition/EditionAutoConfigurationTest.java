// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.edition;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.web.ProStatus;
import com.canarealm.app.web.ProStatusSource;
import java.util.List;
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

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EditionAutoConfiguration.class));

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

    @Configuration(proxyBeanMethods = false)
    static class InstalledStatus {

        @Bean
        ProStatusSource proStatusSource() {
            ProStatus status = new ProStatus(true, "Canarealm Pro license", List.of(
                    new ProStatus.Feature(ProStatus.TOKEN_CANARY, "token canary", true),
                    new ProStatus.Feature(ProStatus.CHAT_ALERTS, "Telegram and Slack alerts", false)));
            return () -> status;
        }
    }
}
