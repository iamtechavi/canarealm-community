// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.canarealm.core.alert.DeliveryException;
import com.canarealm.core.alert.NotificationOutbox;
import com.canarealm.core.alert.Notifier;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.alert.RetryPolicy;
import com.canarealm.core.describe.Names;
import com.canarealm.core.snapshot.SecretRedactor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OutboxSender implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(OutboxSender.class);

    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+");

    private static final int MAX_ERROR_LENGTH = 500;

    private final NotificationOutbox outbox;
    private final Notifier notifier;
    private final RetryPolicy retry;
    private final int batchSize;
    private final Clock clock;
    private final SecretRedactor redactor;
    private final ReentrantLock running = new ReentrantLock();
    private final Map<Long, PendingNotification> sentNotRecorded = new LinkedHashMap<>();
    private volatile Instant holdUntil = Instant.MIN;

    public OutboxSender(NotificationOutbox outbox, Notifier notifier, RetryPolicy retry, int batchSize, Clock clock,
            SecretRedactor redactor) {
        this.outbox = outbox;
        this.notifier = notifier;
        this.retry = retry;
        this.batchSize = batchSize;
        this.clock = clock;
        this.redactor = redactor;
    }

    @Override
    public void run() {
        runOnce();
    }

    public String channel() {
        return notifier.channel();
    }

    public int runOnce() {
        if (!running.tryLock()) {
            return 0;
        }
        try {
            recordEarlierSends();
            if (now().isBefore(holdUntil)) {
                return 0;
            }
            List<PendingNotification> due;
            try {
                due = outbox.due(notifier.channel(), now(), batchSize);
            } catch (RuntimeException e) {
                log.warn("The {} outbox could not be read: {}", notifier.channel(), error(e));
                return 0;
            }
            int sent = 0;
            int attempted = 0;
            for (PendingNotification notification : due) {
                if (sentNotRecorded.containsKey(notification.id())) {
                    continue;
                }
                if (attempted++ > 0 && !pause()) {
                    break;
                }
                Delivery delivery = deliver(notification);
                if (delivery == Delivery.SENT) {
                    sent++;
                } else if (delivery == Delivery.STOP) {
                    break;
                }
            }
            return sent;
        } finally {
            running.unlock();
        }
    }

    private enum Delivery {
        SENT,
        FAILED,
        STOP
    }

    private boolean pause() {
        Duration pause = notifier.pauseBetweenSends();
        if (pause.isZero() || pause.isNegative()) {
            return true;
        }
        try {
            Thread.sleep(pause);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Delivery deliver(PendingNotification notification) {
        Instant attemptedAt = now();
        try {
            notifier.send(notification);
        } catch (DeliveryException e) {
            failed(notification, attemptedAt, error(e), e);
            if (e.retryAfter().isPresent()) {
                holdUntil = attemptedAt.plus(e.retryAfter().get());
                log.info("The {} channel is rate limited: nothing more is sent on it before {}", notification.channel(),
                        holdUntil);
                return Delivery.STOP;
            }
            return Delivery.FAILED;
        } catch (RuntimeException e) {
            failed(notification, attemptedAt, error(e), null);
            return Delivery.FAILED;
        }
        log.info("Notification {} ({} of problem {}) was sent by {}", notification.id(), notification.kind().code(),
                notification.problemId(), notification.channel());
        try {
            outbox.markSent(notification.id(), now());
        } catch (RuntimeException e) {
            sentNotRecorded.put(notification.id(), notification);
            log.warn("Notification {} was sent by {} but could not be marked as sent; it is not sent again while"
                    + " Canarealm runs, and marking it is retried: {}", notification.id(), notification.channel(), error(e));
        }
        return Delivery.SENT;
    }

    private void recordEarlierSends() {
        Iterator<PendingNotification> iterator = sentNotRecorded.values().iterator();
        while (iterator.hasNext()) {
            PendingNotification notification = iterator.next();
            try {
                outbox.markSent(notification.id(), now());
                iterator.remove();
                log.info("Notification {} is now marked as sent", notification.id());
            } catch (RuntimeException e) {
                return;
            }
        }
    }

    int unrecordedSends() {
        return sentNotRecorded.size();
    }

    private void failed(PendingNotification notification, Instant attemptedAt, String error, DeliveryException failure) {
        int attempts = notification.attempts() + 1;
        Optional<Duration> delay = failure != null && failure.permanent() ? Optional.empty() : retry.delayAfter(attempts);
        if (delay.isPresent() && failure != null && failure.retryAfter().isPresent()
                && failure.retryAfter().get().compareTo(delay.get()) > 0) {
            delay = failure.retryAfter();
        }
        try {
            if (failure != null && failure.permanent()) {
                outbox.markFailed(notification.id(), attempts, attemptedAt, error);
                log.warn("Notification {} ({} of problem {}) could not be sent by {} and was given up, because the"
                        + " answer will not change on a retry: {}", notification.id(), notification.kind().code(),
                        notification.problemId(), notification.channel(), error);
                return;
            }
            if (delay.isPresent()) {
                outbox.markRetry(notification.id(), attempts, attemptedAt, attemptedAt.plus(delay.get()), error);
                log.warn("Notification {} ({} of problem {}) could not be sent by {} (attempt {}), next attempt in {}: {}",
                        notification.id(), notification.kind().code(), notification.problemId(), notification.channel(),
                        attempts, delay.get(), error);
            } else {
                outbox.markFailed(notification.id(), attempts, attemptedAt, error);
                log.warn("Notification {} ({} of problem {}) could not be sent by {} and was given up after {} attempts: {}",
                        notification.id(), notification.kind().code(), notification.problemId(), notification.channel(),
                        attempts, error);
            }
        } catch (RuntimeException e) {
            log.warn("The failed attempt of notification {} could not be recorded: {}", notification.id(), error(e));
        }
    }

    String error(Throwable failure) {
        String message = failure.getMessage() == null ? "" : failure.getMessage().lines().findFirst().orElse("").strip();
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String text = failure.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message)
                + (root == failure ? "" : " (" + root.getClass().getSimpleName() + ")");
        String redacted = ADDRESS.matcher(redactor.redact(text)).replaceAll("<address>");
        return Names.truncate(redacted, MAX_ERROR_LENGTH);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
