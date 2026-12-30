// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;

@ExtendWith(OutputCaptureExtension.class)
class AlertConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AlertProperties.class)
    static class Properties {
    }

    private static OutboxSender sender(String channel) {
        OutboxSender sender = mock(OutboxSender.class);
        when(sender.channel()).thenReturn(channel);
        return sender;
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, AlertConfiguration.class)
            .withPropertyValues("canarealm.alerts.sender.initial-delay=PT1H");

    @Test
    void teamsOrPagerDutyAloneTurnTheSendersOnWithTheirNames(CapturedOutput output) {
        runner.withBean("teamsOutboxSender", OutboxSender.class, () -> sender("teams"))
                .withPropertyValues("canarealm.alerts.teams.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(AlertConfiguration.AlertScheduling.class));
        runner.withBean("pagerDutyOutboxSender", OutboxSender.class, () -> sender("pagerduty"))
                .withPropertyValues("canarealm.alerts.pagerduty.enabled=true")
                .run(context -> assertThat(context).hasNotFailed());

        assertThat(output.getAll()).contains("Microsoft Teams alerts are on: the outbox is sent every PT30S")
                .contains("PagerDuty alerts are on: the outbox is sent every PT30S");
    }

    @Test
    void withNoChannelSwitchedOnNothingIsScheduled() {
        runner.withBean("teamsOutboxSender", OutboxSender.class, () -> sender("teams"))
                .run(context -> assertThat(context).doesNotHaveBean(AlertConfiguration.AlertScheduling.class));
    }
}
