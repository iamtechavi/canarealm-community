// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.canarealm.core.alert.NotificationOutbox;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.SecretRedactor;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "canarealm.alerts.mail.enabled")
public class MailAlertConfiguration {

    @Bean
    MailNotifier mailNotifier(ObjectProvider<JavaMailSender> senders, AlertProperties properties) {
        JavaMailSender sender = senders.getIfAvailable();
        if (sender == null) {
            throw new InvalidAlertConfigurationException("canarealm.alerts.mail.enabled is true, but no mail server is"
                    + " configured (spring.mail.host is not set)");
        }
        return new MailNotifier(sender, properties.mail());
    }

    @Bean
    OutboxSender mailOutboxSender(NotificationOutbox outbox, MailNotifier notifier, AlertProperties properties,
            KeycloakTarget target, Environment environment, Clock clock) {
        List<String> secrets = new ArrayList<>(List.of(target.reader().clientSecret(), target.canary().clientSecret()));
        String mailPassword = environment.getProperty("spring.mail.password", "");
        if (!mailPassword.isBlank()) {
            secrets.add(mailPassword);
        }
        return new OutboxSender(outbox, notifier, properties.sender().retryPolicy(), properties.sender().batchSize(),
                clock, new SecretRedactor(secrets));
    }
}
