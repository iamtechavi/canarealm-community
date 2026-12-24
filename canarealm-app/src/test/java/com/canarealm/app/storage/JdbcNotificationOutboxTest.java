// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.SavedSnapshot;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class JdbcNotificationOutboxTest {

    private static final Instant T0 = Instant.parse("2026-12-21T10:00:00Z");

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcNotificationOutbox outbox = database.outbox();
    private final long problem;

    JdbcNotificationOutboxTest() {
        long realm = database.store().realmId(URI.create("http://localhost:8180"), "shop", T0);
        SavedSnapshot first = database.store().saveSnapshot(realm, T0, CanonicalSnapshot.of(CanonicalJson.parse("{}")), null);
        SavedSnapshot second = database.store().saveSnapshot(realm, T0,
                CanonicalSnapshot.of(CanonicalJson.parse("{\"a\":1}")), first.snapshotId());
        problem = problem(realm, second);
    }

    private long problem(long realm, SavedSnapshot snapshot) {
        database.jdbc().sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_at)
                        VALUES (:realm, 'scope-mapping', 's', 'danger', 't', 'e', 'f', '{}', 'open', 1, :change, :snapshot, :at)""")
                .param("realm", realm).param("change", snapshot.changeId()).param("snapshot", snapshot.snapshotId())
                .param("at", OffsetDateTime.ofInstant(T0, ZoneOffset.UTC)).update();
        return database.jdbc().sql("SELECT MAX(id) FROM problem").query(Long.class).single();
    }

    private long queue(String kind, String channel, Instant due) {
        database.jdbc().sql("""
                        INSERT INTO notification (problem_id, kind, channel, status, attempts, next_attempt_at, subject, body,
                            created_at)
                        VALUES (:problem, :kind, :channel, 'pending', 0, :due, :subject, 'body', :due)""")
                .param("problem", problem).param("kind", kind).param("channel", channel)
                .param("due", OffsetDateTime.ofInstant(due, ZoneOffset.UTC)).param("subject", kind + " subject").update();
        return database.jdbc().sql("SELECT MAX(id) FROM notification").query(Long.class).single();
    }

    private Map<String, Object> row(long id) {
        return database.jdbc().sql("SELECT * FROM notification WHERE id = :id").param("id", id).query().singleRow();
    }

    @Test
    void onlyDueNotificationsOfTheChannelAreReturnedAndTheOpenedOneComesFirst() {
        long opened = queue("opened", "mail", T0);
        long resolved = queue("resolved", "mail", T0);

        assertThat(outbox.due("mail", T0.minusSeconds(1), 10)).isEmpty();
        assertThat(outbox.due("other", T0, 10)).isEmpty();
        assertThat(outbox.due("mail", T0, 10)).singleElement().satisfies(notification -> {
            assertThat(notification.id()).isEqualTo(opened);
            assertThat(notification.kind()).isEqualTo(NotificationKind.OPENED);
            assertThat(notification.subject()).isEqualTo("opened subject");
            assertThat(notification.body()).isEqualTo("body");
            assertThat(notification.attempts()).isZero();
        });

        outbox.markSent(opened, T0.plusSeconds(1));
        assertThat(outbox.due("mail", T0.plusSeconds(1), 10)).extracting(PendingNotification::id).containsExactly(resolved);
        assertThat(row(opened)).containsEntry("status", "sent").containsEntry("attempts", 1);
    }

    @Test
    void aRetryMovesTheNextAttemptAndAFailureEndsTheTries() {
        long opened = queue("opened", "mail", T0);
        long resolved = queue("resolved", "mail", T0);

        outbox.markRetry(opened, 1, T0, T0.plusSeconds(30), "MailSendException: refused");
        assertThat(outbox.due("mail", T0.plusSeconds(29), 10)).isEmpty();
        assertThat(outbox.due("mail", T0.plusSeconds(30), 10)).extracting(PendingNotification::attempts).containsExactly(1);
        assertThat(row(opened)).containsEntry("last_error", "MailSendException: refused").containsEntry("status", "pending");

        outbox.markFailed(opened, 2, T0.plusSeconds(30), "e".repeat(3000));
        assertThat(row(opened)).containsEntry("status", "failed").containsEntry("attempts", 2);
        assertThat((String) row(opened).get("last_error")).hasSize(2000);
        assertThat(outbox.due("mail", T0.plusSeconds(30), 10)).extracting(PendingNotification::id).containsExactly(resolved);

        outbox.markSent(opened, T0.plusSeconds(40));
        assertThat(row(opened)).containsEntry("status", "failed");
    }

    @Test
    void theBatchSizeIsRespected() {
        queue("opened", "mail", T0);
        queue("opened", "chat", T0);

        assertThat(outbox.due("mail", T0, 1)).hasSize(1);
        assertThat(outbox.due("mail", T0, 0)).isEmpty();
    }
}
