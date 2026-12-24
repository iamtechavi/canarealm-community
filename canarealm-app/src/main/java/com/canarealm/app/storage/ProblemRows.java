// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.analysis.QueuedNotification;
import com.canarealm.core.describe.Names;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.snapshot.CanonicalJson;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

final class ProblemRows {

    private static final int REASON_LENGTH = 1000;
    private static final int ACCEPTED_BY_LENGTH = 255;

    private final JdbcClient jdbc;

    ProblemRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long insert(long realmId, Finding finding, Long changeId, Long snapshotId, Long canaryRunId, Instant openedAt) {
        return Inserts.id(jdbc.sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_canary_run_id,
                            opened_at)
                        VALUES (:realmId, :ruleId, :subjectKey, :severity, :title, :explanation, :fix, :resolveData, 'open', 1,
                            :changeId, :snapshotId, :canaryRunId, :openedAt)""")
                .param("realmId", realmId)
                .param("ruleId", finding.ruleId())
                .param("subjectKey", finding.subjectKey())
                .param("severity", finding.severity().code())
                .param("title", finding.title())
                .param("explanation", finding.explanation())
                .param("fix", finding.suggestedFix())
                .param("resolveData", CanonicalJson.write(finding.resolveData()))
                .param("changeId", changeId, Types.BIGINT)
                .param("snapshotId", snapshotId, Types.BIGINT)
                .param("canaryRunId", canaryRunId, Types.BIGINT)
                .param("openedAt", Timestamps.of(openedAt)));
    }

    int resolve(long problemId, String resolution, String reason, Long changeId, Long snapshotId, Long canaryRunId,
            Instant resolvedAt) {
        return jdbc.sql("""
                        UPDATE problem SET state = 'resolved', open_marker = NULL, resolution = :resolution,
                            resolved_reason = :reason, resolved_change_id = :changeId, resolved_snapshot_id = :snapshotId,
                            resolved_canary_run_id = :canaryRunId, resolved_at = :resolvedAt
                        WHERE id = :id AND state = 'open'""")
                .param("resolution", resolution)
                .param("reason", reason == null ? null : Names.truncate(reason, REASON_LENGTH), Types.VARCHAR)
                .param("changeId", changeId, Types.BIGINT)
                .param("snapshotId", snapshotId, Types.BIGINT)
                .param("canaryRunId", canaryRunId, Types.BIGINT)
                .param("resolvedAt", Timestamps.of(resolvedAt))
                .param("id", problemId)
                .update();
    }

    int accept(long problemId, long realmId, String resolvedReason, String acceptedBy, String reason, Instant acceptedAt) {
        return jdbc.sql("""
                        UPDATE problem SET state = 'resolved', open_marker = NULL, resolution = 'accepted',
                            resolved_reason = :resolvedReason, resolved_at = :acceptedAt, accepted_at = :acceptedAt,
                            accepted_by = :acceptedBy, accepted_reason = :reason
                        WHERE id = :id AND realm_id = :realmId AND state = 'open'""")
                .param("resolvedReason", Names.truncate(resolvedReason, REASON_LENGTH))
                .param("acceptedAt", Timestamps.of(acceptedAt))
                .param("acceptedBy", Names.truncate(acceptedBy, ACCEPTED_BY_LENGTH))
                .param("reason", reason == null ? null : Names.truncate(reason, REASON_LENGTH), Types.VARCHAR)
                .param("id", problemId)
                .param("realmId", realmId)
                .update();
    }

    int queue(long problemId, List<QueuedNotification> notifications, Instant now) {
        for (QueuedNotification queued : notifications) {
            QueuedNotification notification = new QueuedNotification(queued.channel(), queued.alert().forProblem(problemId));
            jdbc.sql("""
                            INSERT INTO notification (problem_id, kind, channel, status, attempts, next_attempt_at, subject, body,
                                chat_json, created_at)
                            VALUES (:problemId, :kind, :channel, 'pending', 0, :now, :subject, :body, :chat, :now)""")
                    .param("problemId", problemId)
                    .param("kind", notification.alert().kind().code())
                    .param("channel", notification.channel())
                    .param("now", Timestamps.of(now))
                    .param("subject", Names.truncate(notification.alert().subject(), 998))
                    .param("body", notification.alert().body())
                    .param("chat", notification.alert().chat() == null ? null : notification.alert().chat().toJson(),
                            Types.VARCHAR)
                    .update();
        }
        return notifications.size();
    }
}
