// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.analysis.NewProblem;
import com.canarealm.core.analysis.ResolvedProblem;
import com.canarealm.core.canary.CanaryOutcome;
import com.canarealm.core.canary.CanaryRunRecord;
import com.canarealm.core.canary.CanaryRunSummary;
import com.canarealm.core.canary.CanaryStore;
import com.canarealm.core.canary.FailedExpectation;
import com.canarealm.core.canary.RecentChange;
import com.canarealm.core.canary.SavedCanaryRun;
import com.canarealm.core.describe.Names;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.snapshot.CanonicalJson;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

public class JdbcCanaryStore implements CanaryStore {

    private static final int MAX_WHO_EVENTS = 2;

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final JdbcSnapshotStore snapshots;
    private final ProblemRows problemRows;
    private final WhoLines whoLines;

    public JdbcCanaryStore(JdbcClient jdbc, TransactionTemplate transactions, JdbcSnapshotStore snapshots,
            JdbcAnalysisStore analysis) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.snapshots = snapshots;
        this.problemRows = new ProblemRows(jdbc);
        this.whoLines = new WhoLines(jdbc, analysis);
    }

    @Override
    public long realmId(URI serverUrl, String realm, Instant now) {
        return snapshots.realmId(serverUrl, realm, now);
    }

    @Override
    public List<CanaryRunSummary> recentRuns(long realmId, String clientId, int limit) {
        return jdbc.sql("""
                        SELECT id, started_at, outcome FROM canary_run WHERE realm_id = :realmId AND client_id = :clientId
                        ORDER BY id DESC LIMIT :limit""")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .param("limit", limit)
                .query((rs, row) -> summary(rs))
                .list();
    }

    @Override
    public Optional<CanaryRunSummary> lastRun(long realmId, String clientId, CanaryOutcome outcome) {
        return jdbc.sql("""
                        SELECT id, started_at, outcome FROM canary_run
                        WHERE realm_id = :realmId AND client_id = :clientId AND outcome = :outcome
                        ORDER BY id DESC LIMIT 1""")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .param("outcome", outcome.code())
                .query((rs, row) -> summary(rs))
                .optional();
    }

    @Override
    public Optional<CanaryRunSummary> firstRun(long realmId, String clientId) {
        return jdbc.sql("""
                        SELECT id, started_at, outcome FROM canary_run WHERE realm_id = :realmId AND client_id = :clientId
                        ORDER BY id LIMIT 1""")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .query((rs, row) -> summary(rs))
                .optional();
    }

    @Override
    public Optional<OpenProblem> openProblem(long realmId, String ruleId, String subjectKey) {
        return jdbc.sql("""
                        SELECT id, rule_id, subject_key, severity, title, resolve_data, opened_change_id, opened_snapshot_id,
                               opened_at
                        FROM problem WHERE realm_id = :realmId AND rule_id = :ruleId AND subject_key = :subjectKey
                          AND state = 'open'""")
                .param("realmId", realmId)
                .param("ruleId", ruleId)
                .param("subjectKey", subjectKey)
                .query((rs, row) -> new OpenProblem(rs.getLong("id"), rs.getString("rule_id"), rs.getString("subject_key"),
                        Severity.fromCode(rs.getString("severity")), rs.getString("title"),
                        CanonicalJson.parse(rs.getString("resolve_data")), rs.getLong("opened_change_id"),
                        rs.getLong("opened_snapshot_id"), Timestamps.instant(rs, "opened_at"), List.of()))
                .optional();
    }

    @Override
    public Optional<RecentChange> latestChange(long realmId, Instant after, Instant until) {
        Optional<ChangeRow> change = jdbc.sql("""
                        SELECT id, detected_at, previous_snapshot_id, new_snapshot_id FROM change
                        WHERE realm_id = :realmId AND detected_at > :after AND detected_at <= :until
                        ORDER BY id DESC LIMIT 1""")
                .param("realmId", realmId)
                .param("after", Timestamps.of(after))
                .param("until", Timestamps.of(until))
                .query((rs, row) -> new ChangeRow(rs.getLong("id"), Timestamps.instant(rs, "detected_at"),
                        rs.getLong("previous_snapshot_id"), rs.getLong("new_snapshot_id")))
                .optional();
        return change.map(this::describe);
    }

    @Override
    public Optional<RecentChange> likelyCause(long realmId, Instant after, Instant until) {
        Optional<ChangeRow> change = jdbc.sql("""
                        SELECT c.id, c.detected_at, c.previous_snapshot_id, c.new_snapshot_id FROM change c
                        WHERE c.realm_id = :realmId AND c.detected_at > :after AND c.detected_at <= :until
                        ORDER BY CASE WHEN EXISTS (SELECT 1 FROM problem p WHERE p.opened_change_id = c.id
                                AND p.state = 'open' AND p.severity = 'danger') THEN 0 ELSE 1 END, c.id DESC
                        LIMIT 1""")
                .param("realmId", realmId)
                .param("after", Timestamps.of(after))
                .param("until", Timestamps.of(until))
                .query((rs, row) -> new ChangeRow(rs.getLong("id"), Timestamps.instant(rs, "detected_at"),
                        rs.getLong("previous_snapshot_id"), rs.getLong("new_snapshot_id")))
                .optional();
        return change.map(this::describe);
    }

    @Override
    public int changeCount(long realmId, Instant after, Instant until) {
        return jdbc.sql("""
                        SELECT COUNT(*) FROM change
                        WHERE realm_id = :realmId AND detected_at > :after AND detected_at <= :until""")
                .param("realmId", realmId)
                .param("after", Timestamps.of(after))
                .param("until", Timestamps.of(until))
                .query(Long.class)
                .single()
                .intValue();
    }

    @Override
    public SavedCanaryRun save(CanaryRunRecord run) {
        return transactions.execute(status -> {
            long runId = Inserts.id(jdbc.sql("""
                            INSERT INTO canary_run (realm_id, client_id, started_at, finished_at, trigger_kind, outcome,
                                error_kind, error_message, token_lifetime_seconds, likely_change_id)
                            VALUES (:realmId, :clientId, :startedAt, :finishedAt, :trigger, :outcome, :errorKind,
                                :errorMessage, :lifetime, :likelyChangeId)""")
                    .param("realmId", run.realmId())
                    .param("clientId", run.clientId())
                    .param("startedAt", Timestamps.of(run.startedAt()))
                    .param("finishedAt", Timestamps.of(run.finishedAt()))
                    .param("trigger", run.trigger().code())
                    .param("outcome", run.outcome().code())
                    .param("errorKind", run.error() == null ? null : run.error().code(), Types.VARCHAR)
                    .param("errorMessage", run.errorMessage() == null ? null : Names.truncate(run.errorMessage(), 2000),
                            Types.VARCHAR)
                    .param("lifetime", run.tokenLifetimeSeconds(), Types.BIGINT)
                    .param("likelyChangeId", run.likelyChangeId(), Types.BIGINT));
            int seq = 0;
            for (FailedExpectation failure : run.failures()) {
                jdbc.sql("""
                                INSERT INTO canary_failure (canary_run_id, seq, expectation, sentence)
                                VALUES (:runId, :seq, :expectation, :sentence)""")
                        .param("runId", runId)
                        .param("seq", ++seq)
                        .param("expectation", Names.truncate(failure.expectation(), 32))
                        .param("sentence", Names.truncate(failure.sentence(), 1000))
                        .update();
            }
            int queued = 0;
            for (ResolvedProblem resolved : run.resolved()) {
                if (problemRows.resolve(resolved.problem().id(), resolved.kind().code(), resolved.reason(), null, null,
                        runId, run.finishedAt()) == 1) {
                    queued += problemRows.queue(resolved.problem().id(), resolved.notifications(), run.finishedAt());
                }
            }
            List<Long> opened = new ArrayList<>();
            for (NewProblem problem : run.opened()) {
                long problemId = problemRows.insert(run.realmId(), problem.finding(), null, null, runId, run.finishedAt());
                opened.add(problemId);
                queued += problemRows.queue(problemId, problem.notifications(), run.finishedAt());
            }
            return new SavedCanaryRun(runId, opened, queued);
        });
    }

    private RecentChange describe(ChangeRow change) {
        List<String> sentences = jdbc.sql("SELECT sentence FROM change_item WHERE change_id = :id ORDER BY seq")
                .param("id", change.id())
                .query(String.class)
                .list();
        Optional<RecentChange.ChangeProblem> problem = jdbc.sql("""
                        SELECT id, severity, title, suggested_fix, state FROM problem WHERE opened_change_id = :id
                        ORDER BY CASE WHEN state = 'open' THEN 0 ELSE 1 END, CASE WHEN severity = 'danger' THEN 0 ELSE 1 END, id
                        LIMIT 1""")
                .param("id", change.id())
                .query((rs, row) -> new RecentChange.ChangeProblem(rs.getLong("id"),
                        Severity.fromCode(rs.getString("severity")), rs.getString("title"), rs.getString("suggested_fix"),
                        rs.getString("state").equals("open")))
                .optional();
        Optional<Long> item = problem.isPresent()
                ? jdbc.sql("""
                                SELECT ci.id FROM problem_change_item pci JOIN change_item ci ON ci.id = pci.change_item_id
                                WHERE pci.problem_id = :problemId ORDER BY ci.seq LIMIT 1""")
                        .param("problemId", problem.get().id()).query(Long.class).optional()
                : jdbc.sql("SELECT id FROM change_item WHERE change_id = :id ORDER BY seq LIMIT 1")
                        .param("id", change.id()).query(Long.class).optional();
        List<String> who = item.map(id -> whoLines(id, change)).orElse(List.of());
        return new RecentChange(change.id(), change.detectedAt(), sentences, who, problem.orElse(null));
    }

    private List<String> whoLines(long itemId, ChangeRow change) {
        return whoLines.lines(itemId, change.newSnapshotId(), change.previousSnapshotId(), MAX_WHO_EVENTS);
    }

    private static CanaryRunSummary summary(ResultSet rs) throws SQLException {
        return new CanaryRunSummary(rs.getLong("id"), Timestamps.instant(rs, "started_at"),
                CanaryOutcome.fromCode(rs.getString("outcome")));
    }

    private record ChangeRow(long id, Instant detectedAt, long previousSnapshotId, long newSnapshotId) {
    }
}
