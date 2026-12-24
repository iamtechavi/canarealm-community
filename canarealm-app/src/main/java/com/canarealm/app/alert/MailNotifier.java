// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.canarealm.core.alert.Notifier;
import com.canarealm.core.alert.PendingNotification;
import jakarta.mail.Address;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

public class MailNotifier implements Notifier {

    static final String NOTIFICATION_HEADER = "X-Canarealm-Notification";

    private static final Logger log = LoggerFactory.getLogger(MailNotifier.class);

    private final JavaMailSender sender;
    private final AlertProperties.Mail mail;

    public MailNotifier(JavaMailSender sender, AlertProperties.Mail mail) {
        this.sender = sender;
        this.mail = mail;
    }

    @Override
    public String channel() {
        return AlertProperties.MAIL_CHANNEL;
    }

    @Override
    public void send(PendingNotification notification) {
        MimeMessage message = sender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(mail.from());
            helper.setTo(mail.to().toArray(String[]::new));
            helper.setSubject(mail.subject(notification.subject()));
            helper.setText(notification.body(), false);
            message.setHeader(NOTIFICATION_HEADER, String.valueOf(notification.id()));
        } catch (MessagingException e) {
            throw new MailPreparationException("the notification could not be turned into an e-mail", e);
        }
        try {
            sender.send(message);
        } catch (MailSendException e) {
            int delivered = deliveredTo(e);
            if (delivered == 0) {
                throw e;
            }
            log.warn("Notification {} was sent to {} of {} recipients; the mail server rejected the others",
                    notification.id(), delivered, mail.to().size());
        }
    }

    static int deliveredTo(MailSendException failure) {
        for (Exception cause : failure.getFailedMessages().values()) {
            if (cause instanceof SendFailedException partial) {
                Address[] sent = partial.getValidSentAddresses();
                return sent == null ? 0 : sent.length;
            }
        }
        return 0;
    }
}
