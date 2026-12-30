// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.canarealm.core.alert.Notifier;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration(proxyBeanMethods = false)
public class AlertConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AlertConfiguration.class);

    @Bean
    AlertChannels alertChannels(ObjectProvider<Notifier> notifiers) {
        return new AlertChannels(notifiers.orderedStream().map(Notifier::channel).collect(Collectors.toSet()));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Conditional(AnyChannelSwitchedOn.class)
    @ConditionalOnBooleanProperty(name = "canarealm.scheduler.enabled", matchIfMissing = true)
    static class AlertScheduling implements SchedulingConfigurer {

        private final ObjectProvider<OutboxSender> senders;
        private final AlertProperties properties;

        AlertScheduling(ObjectProvider<OutboxSender> senders, AlertProperties properties) {
            this.senders = senders;
            this.properties = properties;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar registrar) {
            List<OutboxSender> all = senders.orderedStream().toList();
            for (OutboxSender sender : all) {
                registrar.addFixedRateTask(new FixedRateTask(sender, properties.sender().interval(),
                        properties.sender().initialDelay()));
                if (sender.channel().equals(AlertProperties.MAIL_CHANNEL)) {
                    log.info("Mail alerts are on: the outbox is sent every {} to {} recipient(s)",
                            properties.sender().interval(), properties.mail().to().size());
                } else {
                    log.info("{} alerts are on: the outbox is sent every {}",
                            AlertChannels.displayName(sender.channel()), properties.sender().interval());
                }
            }
        }
    }

    static class AnyChannelSwitchedOn extends AnyNestedCondition {

        AnyChannelSwitchedOn() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBooleanProperty(name = "canarealm.alerts.mail.enabled")
        static class Mail {
        }

        @ConditionalOnBooleanProperty(name = "canarealm.alerts.telegram.enabled")
        static class Telegram {
        }

        @ConditionalOnBooleanProperty(name = "canarealm.alerts.slack.enabled")
        static class Slack {
        }

        @ConditionalOnBooleanProperty(name = "canarealm.alerts.teams.enabled")
        static class WorkflowCards {
        }

        @ConditionalOnBooleanProperty(name = "canarealm.alerts.pagerduty.enabled")
        static class IncidentEvents {
        }
    }
}
