// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.canarealm.core.alert.RetryPolicy;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("canarealm.alerts")
public record AlertProperties(@DefaultValue Mail mail, @DefaultValue Sender sender) {

    public static final String MAIL_CHANNEL = "mail";

    public record Mail(@DefaultValue("false") boolean enabled, String from, List<String> to,
            @DefaultValue("[Canarealm]") String subjectPrefix) {

        public Mail {
            to = to == null ? List.of() : to.stream().map(String::strip).filter(address -> !address.isEmpty()).toList();
            from = from == null ? "" : from.strip();
            subjectPrefix = subjectPrefix == null ? "" : subjectPrefix.strip();
            if (enabled) {
                if (from.isEmpty()) {
                    throw new IllegalArgumentException("canarealm.alerts.mail.from must be set when mail alerts are enabled");
                }
                if (to.isEmpty()) {
                    throw new IllegalArgumentException("canarealm.alerts.mail.to must name at least one address when mail"
                            + " alerts are enabled");
                }
                check(from, "canarealm.alerts.mail.from");
                to.forEach(address -> check(address, "canarealm.alerts.mail.to"));
            }
        }

        public String subject(String text) {
            return subjectPrefix.isEmpty() ? text : subjectPrefix + " " + text;
        }

        private static void check(String address, String property) {
            try {
                new InternetAddress(address, true);
            } catch (AddressException e) {
                throw new IllegalArgumentException(property + " contains an invalid e-mail address");
            }
        }

        @Override
        public String toString() {
            return "Mail[enabled=" + enabled + ", recipients=" + to.size() + ", subjectPrefix=" + subjectPrefix + "]";
        }
    }

    public record Sender(@DefaultValue("PT30S") Duration interval, @DefaultValue("PT15S") Duration initialDelay,
            @DefaultValue("20") int batchSize, @DefaultValue("10") int maxAttempts,
            @DefaultValue("PT30S") Duration firstRetry, @DefaultValue("PT30M") Duration maxRetry) {

        public Sender {
            if (interval == null || interval.compareTo(Duration.ofSeconds(1)) < 0) {
                throw new IllegalArgumentException("canarealm.alerts.sender.interval must be at least PT1S");
            }
            if (initialDelay == null || initialDelay.isNegative()) {
                throw new IllegalArgumentException("canarealm.alerts.sender.initial-delay must not be negative");
            }
            if (batchSize < 1) {
                throw new IllegalArgumentException("canarealm.alerts.sender.batch-size must be at least 1");
            }
            retryPolicy(firstRetry, maxRetry, maxAttempts);
        }

        public RetryPolicy retryPolicy() {
            return retryPolicy(firstRetry, maxRetry, maxAttempts);
        }

        private static RetryPolicy retryPolicy(Duration firstRetry, Duration maxRetry, int maxAttempts) {
            try {
                return new RetryPolicy(firstRetry, maxRetry, maxAttempts);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("canarealm.alerts.sender: " + e.getMessage());
            }
        }
    }
}
