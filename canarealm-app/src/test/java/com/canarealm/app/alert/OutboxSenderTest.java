// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.keycloak.MutableClock;
import com.canarealm.core.alert.DeliveryException;
import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.NotificationOutbox;
import com.canarealm.core.alert.Notifier;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.alert.RetryPolicy;
import com.canarealm.core.snapshot.SecretRedactor;
import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;

@ExtendWith(OutputCaptureExtension.class)
class OutboxSenderTest {

    private static final String SECRET = "smtp-password-for-tests";

    private final MutableClock clock = new MutableClock();
    private final FakeOutbox outbox = new FakeOutbox();
    private final List<Long> delivered = new ArrayList<>();
    private Consumer<PendingNotification> delivery = notification -> delivered.add(notification.id());
    private Duration pause = Duration.ZERO;
    private final Notifier notifier = new Notifier() {
        @Override
        public String channel() {
            return "mail";
        }

        @Override
        public void send(PendingNotification notification) {
            delivery.accept(notification);
        }

        @Override
        public Duration pauseBetweenSends() {
            return pause;
        }
    };
    private final OutboxSender sender = new OutboxSender(outbox, notifier,
            new RetryPolicy(Duration.ofSeconds(30), Duration.ofMinutes(2), 4), 20, clock,
            new SecretRedactor(List.of(SECRET)));

    @Test
    void dueNotificationsAreSentAndMarkedAsSent(CapturedOutput output) {
        outbox.add(1, clock.instant());
        outbox.add(2, clock.instant().plusSeconds(60));

        assertThat(sender.runOnce()).isEqualTo(1);

        assertThat(delivered).containsExactly(1L);
        assertThat(outbox.status(1)).isEqualTo("sent");
        assertThat(outbox.status(2)).isEqualTo("pending");
        assertThat(output).contains("Notification 1 (opened of problem 10) was sent by mail");
    }

    @Test
    void aFailedSendIsRetriedWithADoublingDelayAndGivenUpAtTheEnd(CapturedOutput output) {
        delivery = notification -> {
            throw new MailSendException("Mail server connection failed for secops@lab.local with " + SECRET,
                    new ConnectException("Connection refused"));
        };
        outbox.add(1, clock.instant());
        List<Duration> delays = new ArrayList<>();
        for (int attempt = 1; attempt <= 4; attempt++) {
            Instant before = clock.instant();
            assertThat(sender.runOnce()).isZero();
            if (outbox.status(1).equals("pending")) {
                delays.add(Duration.between(before, outbox.next(1)));
                clock.advance(Duration.between(before, outbox.next(1)));
            }
        }

        assertThat(delays).containsExactly(Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(2));
        assertThat(outbox.status(1)).isEqualTo("failed");
        assertThat(outbox.attempts(1)).isEqualTo(4);
        assertThat(outbox.error(1)).isEqualTo("MailSendException: Mail server connection failed for <address> with ******"
                + " (ConnectException)");
        assertThat(output.getAll()).contains("was given up after 4 attempts").doesNotContain(SECRET, "secops@lab.local");
    }

    @Test
    void aBrokenOutboxOrBookkeepingNeverThrows() {
        outbox.failDue = true;
        assertThat(sender.runOnce()).isZero();

        outbox.failDue = false;
        outbox.failMarks = true;
        outbox.add(1, clock.instant());
        assertThat(sender.runOnce()).isEqualTo(1);
        delivery = notification -> {
            throw new IllegalStateException("boom");
        };
        outbox.add(2, clock.instant());
        sender.runOnce();
    }

    @Test
    void aSentMailThatCannotBeMarkedIsNotSentAgain(CapturedOutput output) {
        outbox.add(1, clock.instant());
        outbox.failMarks = true;

        assertThat(sender.runOnce()).isEqualTo(1);
        assertThat(sender.runOnce()).isZero();
        assertThat(sender.runOnce()).isZero();
        assertThat(delivered).containsExactly(1L);
        assertThat(outbox.status(1)).isEqualTo("pending");
        assertThat(sender.unrecordedSends()).isEqualTo(1);

        outbox.failMarks = false;
        assertThat(sender.runOnce()).isZero();
        assertThat(outbox.status(1)).isEqualTo("sent");
        assertThat(sender.unrecordedSends()).isZero();
        assertThat(delivered).containsExactly(1L);
        assertThat(output).contains("Notification 1 is now marked as sent");
    }

    @Test
    void runsDoNotOverlap() throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        delivery = notification -> {
            sending.countDown();
            try {
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        outbox.add(1, clock.instant());

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(sender::runOnce);
        assertThat(sending.await(5, TimeUnit.SECONDS)).isTrue();
        int second = sender.runOnce();
        release.countDown();

        assertThat(second).isZero();
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(1);
    }

    @Test
    void aPermanentRefusalIsGivenUpAtOnce(CapturedOutput output) {
        delivery = notification -> {
            throw DeliveryException.permanent("Telegram answered HTTP 403: Forbidden: bot was blocked by the user");
        };
        outbox.add(1, clock.instant());

        assertThat(sender.runOnce()).isZero();

        assertThat(outbox.status(1)).isEqualTo("failed");
        assertThat(outbox.attempts(1)).isEqualTo(1);
        assertThat(outbox.error(1)).isEqualTo("DeliveryException: Telegram answered HTTP 403: Forbidden: bot was blocked by"
                + " the user");
        assertThat(output).contains("could not be sent by mail and was given up, because the answer will not change");
    }

    @Test
    void aRateLimitWaitsAtLeastAsLongAsAskedAndStopsTheRun() {
        delivery = notification -> {
            throw DeliveryException.rateLimited("Slack answered HTTP 429", Duration.ofMinutes(5));
        };
        outbox.add(1, clock.instant());
        outbox.add(2, clock.instant());

        assertThat(sender.runOnce()).isZero();

        assertThat(Duration.between(clock.instant(), outbox.next(1))).isEqualTo(Duration.ofMinutes(5));
        assertThat(outbox.attempts(2)).isZero();
        assertThat(outbox.status(2)).isEqualTo("pending");
    }

    @Test
    void aRateLimitHoldsTheWholeChannelUntilTheWaitIsOver() {
        List<Long> attempts = new ArrayList<>();
        delivery = notification -> {
            attempts.add(notification.id());
            if (attempts.size() == 1) {
                throw DeliveryException.rateLimited("Telegram answered HTTP 429", Duration.ofSeconds(60));
            }
            delivered.add(notification.id());
        };
        outbox.add(1, clock.instant());
        outbox.add(2, clock.instant());

        assertThat(sender.runOnce()).isZero();
        clock.advance(Duration.ofSeconds(30));
        assertThat(sender.runOnce()).isZero();
        assertThat(attempts).containsExactly(1L);
        assertThat(outbox.attempts(2)).isZero();

        clock.advance(Duration.ofSeconds(31));
        assertThat(sender.runOnce()).isEqualTo(2);
        assertThat(delivered).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void aShortRetryAfterDoesNotShortenTheBackoff() {
        delivery = notification -> {
            throw DeliveryException.rateLimited("Telegram answered HTTP 429", Duration.ofSeconds(3));
        };
        outbox.add(1, clock.instant());

        sender.runOnce();

        assertThat(Duration.between(clock.instant(), outbox.next(1))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void chatChannelsPauseBetweenTwoSends() {
        pause = Duration.ofMillis(150);
        List<Long> times = new ArrayList<>();
        delivery = notification -> times.add(System.nanoTime());
        outbox.add(1, clock.instant());
        outbox.add(2, clock.instant());
        outbox.add(3, clock.instant());

        assertThat(sender.runOnce()).isEqualTo(3);

        assertThat(Duration.ofNanos(times.get(1) - times.get(0))).isGreaterThanOrEqualTo(Duration.ofMillis(140));
        assertThat(Duration.ofNanos(times.get(2) - times.get(1))).isGreaterThanOrEqualTo(Duration.ofMillis(140));
        assertThat(sender.channel()).isEqualTo("mail");
    }

    private static final class FakeOutbox implements NotificationOutbox {

        private final Map<Long, PendingNotification> pending = new LinkedHashMap<>();
        private final Map<Long, String> status = new LinkedHashMap<>();
        private final Map<Long, Instant> next = new LinkedHashMap<>();
        private final Map<Long, String> errors = new LinkedHashMap<>();
        private final Map<Long, Integer> attempts = new LinkedHashMap<>();
        boolean failDue;
        boolean failMarks;

        synchronized void add(long id, Instant due) {
            pending.put(id, new PendingNotification(id, 10, NotificationKind.OPENED, "mail", "subject", "body", 0));
            status.put(id, "pending");
            next.put(id, due);
            attempts.put(id, 0);
        }

        String status(long id) {
            return status.get(id);
        }

        Instant next(long id) {
            return next.get(id);
        }

        String error(long id) {
            return errors.get(id);
        }

        int attempts(long id) {
            return attempts.get(id);
        }

        @Override
        public synchronized List<PendingNotification> due(String channel, Instant now, int limit) {
            if (failDue) {
                throw new IllegalStateException("database is down");
            }
            return pending.values().stream().filter(n -> status.get(n.id()).equals("pending") && !next.get(n.id()).isAfter(now))
                    .map(n -> new PendingNotification(n.id(), n.problemId(), n.kind(), n.channel(), n.subject(), n.body(),
                            attempts.get(n.id())))
                    .limit(limit).toList();
        }

        @Override
        public synchronized void markSent(long id, Instant sentAt) {
            mark();
            status.put(id, "sent");
        }

        @Override
        public synchronized void markRetry(long id, int attempts, Instant attemptedAt, Instant nextAttemptAt, String error) {
            mark();
            this.attempts.put(id, attempts);
            next.put(id, nextAttemptAt);
            errors.put(id, error);
        }

        @Override
        public synchronized void markFailed(long id, int attempts, Instant attemptedAt, String error) {
            mark();
            this.attempts.put(id, attempts);
            status.put(id, "failed");
            errors.put(id, error);
        }

        private void mark() {
            if (failMarks) {
                throw new IllegalStateException("connection lost");
            }
        }
    }
}
