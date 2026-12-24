// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.PendingNotification;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class MailNotifierTest {

    @RegisterExtension
    static final GreenMailExtension MAIL = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

    private static final PendingNotification NOTIFICATION = new PendingNotification(42, 7, NotificationKind.OPENED, "mail",
            "DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'",
            "DANGER: Role SALES_MANAGER was added\n\nWhat changed\n- Rolle für Käufer\n", 0);

    private static JavaMailSenderImpl sender(int port) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("127.0.0.1");
        sender.setPort(port);
        return sender;
    }

    @Test
    void sendsOnePlainTextMailToEveryRecipientWithThePrefix() throws Exception {
        MailNotifier notifier = new MailNotifier(sender(MAIL.getSmtp().getPort()), new AlertProperties.Mail(true,
                "canarealm@lab.local", List.of("secops@lab.local", "oncall@lab.local"), "[Canarealm]"));

        notifier.send(NOTIFICATION);

        MimeMessage[] received = MAIL.getReceivedMessages();
        assertThat(received).hasSize(2);
        MimeMessage message = received[0];
        assertThat(message.getSubject())
                .isEqualTo("[Canarealm] DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(message.getFrom()[0].toString()).isEqualTo("canarealm@lab.local");
        assertThat(message.getAllRecipients()).extracting(Object::toString)
                .containsExactly("secops@lab.local", "oncall@lab.local");
        assertThat(message.getContentType()).startsWith("text/plain").containsIgnoringCase("charset=UTF-8");
        assertThat(message.getHeader(MailNotifier.NOTIFICATION_HEADER)).containsExactly("42");
        assertThat(message.getContent().toString()).contains("Rolle für Käufer");
        assertThat(GreenMailUtil.getBody(message)).contains("What changed");
        assertThat(notifier.channel()).isEqualTo("mail");
    }

    @Test
    void anEmptyPrefixLeavesTheSubjectAlone() throws Exception {
        new MailNotifier(sender(MAIL.getSmtp().getPort()),
                new AlertProperties.Mail(true, "canarealm@lab.local", List.of("secops@lab.local"), "")).send(NOTIFICATION);

        assertThat(MAIL.getReceivedMessages()[0].getSubject()).startsWith("DANGER realm shop:");
    }

    @Test
    void aMailThatReachedSomeRecipientsCountsAsSent() throws Exception {
        Address[] sent = {new InternetAddress("secops@lab.local")};
        Address[] invalid = {new InternetAddress("former-admin@lab.local")};
        JavaMailSenderImpl partial = new JavaMailSenderImpl() {
            @Override
            public void send(MimeMessage... messages) {
                throw new MailSendException(Map.of(messages[0],
                        new SendFailedException("550 mailbox unavailable", null, sent, new Address[0], invalid)));
            }
        };
        JavaMailSenderImpl rejected = new JavaMailSenderImpl() {
            @Override
            public void send(MimeMessage... messages) {
                throw new MailSendException(Map.of(messages[0], new SendFailedException("550 mailbox unavailable")));
            }
        };
        AlertProperties.Mail settings = new AlertProperties.Mail(true, "canarealm@lab.local",
                List.of("secops@lab.local", "former-admin@lab.local"), "[Canarealm]");

        new MailNotifier(partial, settings).send(NOTIFICATION);
        assertThatThrownBy(() -> new MailNotifier(rejected, settings).send(NOTIFICATION))
                .isInstanceOf(MailSendException.class);
    }

    @Test
    void anUnreachableServerIsAMailException() {
        MailNotifier notifier = new MailNotifier(sender(1), new AlertProperties.Mail(true, "canarealm@lab.local",
                List.of("secops@lab.local"), "[Canarealm]"));

        assertThatThrownBy(() -> notifier.send(NOTIFICATION)).isInstanceOf(MailException.class);
    }
}
