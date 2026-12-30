// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.alert.AlertRenderer;
import com.canarealm.core.alert.ChatSummary;
import com.canarealm.core.alert.ClosedProblem;
import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.alert.NotificationOutbox;
import com.canarealm.core.alert.PendingNotification;
import com.canarealm.core.analysis.QueuedNotification;
import com.canarealm.core.describe.Names;
import com.canarealm.core.rules.Severity;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

public class JdbcNotificationOutbox implements NotificationOutbox {

    private static final int MAX_ERROR_LENGTH = 2000;

    private final JdbcClient jdbc;
    private final ProblemRows rows;
    private final AlertRenderer renderer = new AlertRenderer();

    public JdbcNotificationOutbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rows = new ProblemRows(jdbc);
    }

    public int queueClosings(String channel, Instant now, int limit) {
        List<ClosedProblem> closed = jdbc.sql("""
                        SELECT p.id, p.title, p.rule_id, p.subject_key, p.severity, p.resolution, p.resolved_reason,
                            p.resolved_at, r.name
                        FROM notification o
                        JOIN problem p ON p.id = o.problem_id
                        JOIN realm r ON r.id = p.realm_id
                        WHERE o.channel = :channel AND o.kind = 'opened' AND o.status <> 'failed' AND p.state = 'resolved'
                          AND NOT EXISTS (SELECT 1 FROM notification c
                                          WHERE c.problem_id = p.id AND c.channel = :channel AND c.kind = 'resolved')
                        ORDER BY p.id
                        LIMIT :limit""")
                .param("channel", channel)
                .param("limit", limit)
                .query((rs, row) -> new ClosedProblem(rs.getLong("id"), rs.getString("name"), rs.getString("title"),
                        Severity.fromCode(rs.getString("severity")), rs.getString("rule_id"), rs.getString("subject_key"),
                        rs.getString("resolution"), rs.getString("resolved_reason"), Timestamps.instant(rs, "resolved_at")))
                .list();
        int queued = 0;
        for (ClosedProblem problem : closed) {
            try {
                queued += rows.queue(problem.problemId(), List.of(new QueuedNotification(channel,
                        renderer.closed(problem))), now);
            } catch (DataIntegrityViolationException e) {
                continue;
            }
        }
        return queued;
    }

    @Override
    public List<PendingNotification> due(String channel, Instant now, int limit) {
        return jdbc.sql("""
                        SELECT n.id, n.problem_id, n.kind, n.channel, n.subject, n.body, n.attempts, n.chat_json
                        FROM notification n
                        WHERE n.channel = :channel AND n.status = 'pending' AND n.next_attempt_at <= :now
                          AND NOT EXISTS (SELECT 1 FROM notification p
                                          WHERE p.problem_id = n.problem_id AND p.channel = n.channel
                                            AND p.status = 'pending' AND p.id < n.id)
                        ORDER BY n.id
                        LIMIT :limit""")
                .param("channel", channel)
                .param("now", Timestamps.of(now))
                .param("limit", limit)
                .query((rs, row) -> new PendingNotification(rs.getLong("id"), rs.getLong("problem_id"),
                        NotificationKind.fromCode(rs.getString("kind")), rs.getString("channel"), rs.getString("subject"),
                        rs.getString("body"), rs.getInt("attempts"), chat(rs.getString("chat_json"))))
                .list();
    }

    private static ChatSummary chat(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return ChatSummary.fromJson(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void markSent(long notificationId, Instant sentAt) {
        jdbc.sql("""
                        UPDATE notification SET status = 'sent', sent_at = :sentAt, last_attempt_at = :sentAt,
                            attempts = attempts + 1, last_error = NULL
                        WHERE id = :id AND status = 'pending'""")
                .param("sentAt", Timestamps.of(sentAt))
                .param("id", notificationId)
                .update();
    }

    @Override
    public void markRetry(long notificationId, int attempts, Instant attemptedAt, Instant nextAttemptAt, String error) {
        jdbc.sql("""
                        UPDATE notification SET attempts = :attempts, last_attempt_at = :attemptedAt,
                            next_attempt_at = :nextAttemptAt, last_error = :error
                        WHERE id = :id AND status = 'pending'""")
                .param("attempts", attempts)
                .param("attemptedAt", Timestamps.of(attemptedAt))
                .param("nextAttemptAt", Timestamps.of(nextAttemptAt))
                .param("error", Names.truncate(error, MAX_ERROR_LENGTH))
                .param("id", notificationId)
                .update();
    }

    @Override
    public void markFailed(long notificationId, int attempts, Instant attemptedAt, String error) {
        jdbc.sql("""
                        UPDATE notification SET status = 'failed', attempts = :attempts, last_attempt_at = :attemptedAt,
                            last_error = :error
                        WHERE id = :id AND status = 'pending'""")
                .param("attempts", attempts)
                .param("attemptedAt", Timestamps.of(attemptedAt))
                .param("error", Names.truncate(error, MAX_ERROR_LENGTH))
                .param("id", notificationId)
                .update();
    }
}
