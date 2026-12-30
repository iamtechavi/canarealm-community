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
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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

    private void close(long id, String resolution, String reason) {
        boolean accepted = resolution.equals("accepted");
        OffsetDateTime at = OffsetDateTime.ofInstant(T0.plusSeconds(60), ZoneOffset.UTC);
        database.jdbc().sql("""
                        UPDATE problem SET state = 'resolved', open_marker = NULL, resolution = :resolution,
                            resolved_reason = :reason, resolved_at = :at,
                            resolved_change_id = (SELECT opened_change_id FROM problem WHERE id = :id AND :accepted = FALSE),
                            accepted_at = CASE WHEN :accepted THEN :at END,
                            accepted_by = CASE WHEN :accepted THEN 'admin' END
                        WHERE id = :id""")
                .param("resolution", resolution).param("reason", reason, Types.VARCHAR).param("at", at)
                .param("accepted", accepted).param("id", id).update();
    }

    private List<String> rows(String channel) {
        return database.jdbc().sql("SELECT kind || ' ' || status FROM notification WHERE channel = :channel ORDER BY id")
                .param("channel", channel).query(String.class).list();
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

    @Test
    void aClosedProblemWithAnOpenedRowGetsOneClosingRowOnThatChannelOnly() {
        long opened = queue("opened", "pager", T0);
        queue("opened", "mail", T0);
        outbox.markSent(opened, T0);
        close(problem, "accepted", "it was accepted in Canarealm by admin");

        assertThat(outbox.queueClosings("pager", T0.plusSeconds(90), 10)).isEqualTo(1);
        assertThat(outbox.queueClosings("pager", T0.plusSeconds(91), 10)).isZero();

        assertThat(rows("pager")).containsExactly("opened sent", "resolved pending");
        assertThat(rows("mail")).containsExactly("opened pending");
        PendingNotification closing = outbox.due("pager", T0.plusSeconds(90), 10).getFirst();
        assertThat(closing.kind()).isEqualTo(NotificationKind.RESOLVED);
        assertThat(closing.problemId()).isEqualTo(problem);
        assertThat(closing.subject()).isEqualTo("ACCEPTED realm shop: t");
        assertThat(closing.body()).contains("Closed because it was accepted in Canarealm by admin.")
                .contains("Closed: 2026-12-21 10:01:00 UTC").contains("Rule: scope-mapping, severity was DANGER");
        assertThat(closing.chat().label()).isEqualTo("ACCEPTED");
        assertThat(closing.chat().problemId()).isEqualTo(problem);
    }

    @Test
    void aReplacedProblemWaitsBehindItsOwnOpenedRow() {
        long opened = queue("opened", "pager", T0);
        close(problem, "replaced", "replaced by a newer problem: x");

        assertThat(outbox.queueClosings("pager", T0, 10)).isEqualTo(1);
        assertThat(outbox.due("pager", T0, 10)).extracting(PendingNotification::id).containsExactly(opened);
        outbox.markSent(opened, T0);
        assertThat(outbox.due("pager", T0, 10)).singleElement()
                .satisfies(notification -> assertThat(notification.subject()).startsWith("REPLACED realm shop: "));
    }

    @Test
    void nothingIsQueuedForOpenProblemsFailedOpenedRowsOrProblemsThatHaveAClosingRow() {
        long opened = queue("opened", "pager", T0);
        assertThat(outbox.queueClosings("pager", T0, 10)).isZero();

        close(problem, "fixed", "done");
        queue("resolved", "pager", T0);
        assertThat(outbox.queueClosings("pager", T0, 10)).isZero();
        assertThat(rows("pager")).containsExactly("opened pending", "resolved pending");

        database.jdbc().sql("DELETE FROM notification WHERE kind = 'resolved'").update();
        outbox.markFailed(opened, 1, T0, "refused");
        assertThat(outbox.queueClosings("pager", T0, 10)).isZero();
        assertThat(outbox.queueClosings("mail", T0, 10)).isZero();
    }

    @Test
    void theLimitIsRespected() {
        queue("opened", "pager", T0);
        close(problem, "accepted", null);

        assertThat(outbox.queueClosings("pager", T0, 0)).isZero();
        assertThat(outbox.queueClosings("pager", T0, 1)).isEqualTo(1);
        assertThat(rows("pager")).containsExactly("opened pending", "resolved pending");
    }
}
