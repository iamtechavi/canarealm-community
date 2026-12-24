// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.app.storage.UndoRows.CanaryAfter;
import com.canarealm.app.storage.UndoRows.Item;
import com.canarealm.app.storage.UndoRows.LaterChange;
import com.canarealm.app.storage.UndoRows.NewRun;
import com.canarealm.app.storage.UndoRows.NewStep;
import com.canarealm.app.storage.UndoRows.Run;
import com.canarealm.app.storage.UndoRows.RunPage;
import com.canarealm.app.storage.UndoRows.Step;
import com.canarealm.core.describe.Names;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

public class JdbcUndoStore {

    private static final int SHORT = 255;
    private static final int SENTENCE = 1000;
    private static final int MESSAGE = 2000;

    private static final String RUN_COLUMNS = """
            r.id, r.realm_id, r.change_id, r.problem_id, r.requested_by, r.writer_realm, r.writer_client_id,
            r.plan_digest, r.step_count, r.started_at, r.finished_at, r.outcome, r.result_check_run_id,
            r.result_snapshot_id, r.result_change_id, r.result_hash, r.check_message, r.error_message,
            (SELECT COUNT(*) FROM undo_step s WHERE s.undo_run_id = r.id
                AND s.status IN ('done', 'different', 'unchecked')) AS written,
            (SELECT COUNT(*) FROM undo_step s WHERE s.undo_run_id = r.id AND s.status = 'failed') AS failed,
            (SELECT COUNT(*) FROM undo_step s WHERE s.undo_run_id = r.id AND s.status = 'unknown') AS unknown_steps,
            (SELECT COUNT(*) FROM undo_step s WHERE s.undo_run_id = r.id AND s.status IN ('not-run', 'planned'))
                AS not_run
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcUndoStore(JdbcClient jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public Optional<Long> start(NewRun run) {
        try {
            return Optional.ofNullable(transactions.execute(status -> {
                long id = Inserts.id(jdbc.sql("""
                                INSERT INTO undo_run (realm_id, change_id, problem_id, requested_by, writer_realm,
                                    writer_client_id, plan_digest, plan_json, step_count, started_at, outcome, running_marker)
                                VALUES (:realmId, :changeId, :problemId, :requestedBy, :writerRealm, :writerClientId,
                                    :digest, :plan, :steps, :startedAt, 'running', 1)""")
                        .param("realmId", run.realmId())
                        .param("changeId", run.changeId())
                        .param("problemId", run.problemId(), Types.BIGINT)
                        .param("requestedBy", Names.truncate(run.requestedBy(), SHORT))
                        .param("writerRealm", Names.truncate(run.writerRealm(), SHORT))
                        .param("writerClientId", Names.truncate(run.writerClientId(), SHORT))
                        .param("digest", run.planDigest())
                        .param("plan", run.planJson())
                        .param("steps", run.steps().size())
                        .param("startedAt", Timestamps.of(run.startedAt())));
                for (NewStep step : run.steps()) {
                    jdbc.sql("""
                                    INSERT INTO undo_step (undo_run_id, seq, kind, sentence, item_seqs, status)
                                    VALUES (:runId, :seq, :kind, :sentence, :items, :status)""")
                            .param("runId", id)
                            .param("seq", step.seq())
                            .param("kind", step.kind())
                            .param("sentence", Names.truncate(step.sentence(), SENTENCE))
                            .param("items", Names.truncate(step.itemSeqs(), SHORT))
                            .param("status", step.status())
                            .update();
                }
                return id;
            }));
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
    }

    public void step(long runId, int seq, String status, Integer httpStatus, String detail, Instant finishedAt) {
        jdbc.sql("""
                        UPDATE undo_step SET status = :status, http_status = :http, detail = :detail, finished_at = :at
                        WHERE undo_run_id = :runId AND seq = :seq""")
                .param("status", status)
                .param("http", httpStatus, Types.INTEGER)
                .param("detail", detail == null ? null : Names.truncate(Names.oneLine(detail), SENTENCE), Types.VARCHAR)
                .param("at", Timestamps.of(finishedAt))
                .param("runId", runId)
                .param("seq", seq)
                .update();
    }

    public void finish(long runId, String outcome, Instant finishedAt, Long checkRunId, Long snapshotId, Long changeId,
            String hash, String checkMessage, String error) {
        jdbc.sql("""
                        UPDATE undo_run SET outcome = :outcome, running_marker = NULL, finished_at = :at,
                            result_check_run_id = :checkRunId, result_snapshot_id = :snapshotId,
                            result_change_id = :changeId, result_hash = :hash, check_message = :checkMessage,
                            error_message = :error
                        WHERE id = :id AND outcome = 'running'""")
                .param("outcome", outcome)
                .param("at", Timestamps.of(finishedAt))
                .param("checkRunId", checkRunId, Types.BIGINT)
                .param("snapshotId", snapshotId, Types.BIGINT)
                .param("changeId", changeId, Types.BIGINT)
                .param("hash", hash, Types.VARCHAR)
                .param("checkMessage", checkMessage == null ? null : Names.truncate(checkMessage, MESSAGE), Types.VARCHAR)
                .param("error", error == null ? null : Names.truncate(error, MESSAGE), Types.VARCHAR)
                .param("id", runId)
                .update();
    }

    public int interruptRunning(Instant at) {
        return jdbc.sql("""
                        UPDATE undo_run SET outcome = 'interrupted', running_marker = NULL, finished_at = :at
                        WHERE outcome = 'running'""")
                .param("at", Timestamps.of(at))
                .update();
    }

    public Optional<Run> run(long realmId, long runId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM undo_run r WHERE r.id = :id AND r.realm_id = :realmId")
                .param("id", runId)
                .param("realmId", realmId)
                .query(JdbcUndoStore::run)
                .optional();
    }

    public List<Step> steps(long runId) {
        return jdbc.sql("""
                        SELECT seq, kind, sentence, item_seqs, status, http_status, detail, finished_at
                        FROM undo_step WHERE undo_run_id = :runId ORDER BY seq""")
                .param("runId", runId)
                .query((rs, row) -> new Step(rs.getInt("seq"), rs.getString("kind"), rs.getString("sentence"),
                        rs.getString("item_seqs"), rs.getString("status"), (Integer) rs.getObject("http_status"),
                        rs.getString("detail"), Timestamps.instant(rs, "finished_at")))
                .list();
    }

    public RunPage runs(long realmId, int offset, int limit) {
        int total = jdbc.sql("SELECT COUNT(*) FROM undo_run WHERE realm_id = :realmId").param("realmId", realmId)
                .query(Integer.class).single();
        List<Run> runs = jdbc.sql("SELECT " + RUN_COLUMNS + """
                         FROM undo_run r WHERE r.realm_id = :realmId ORDER BY r.id DESC LIMIT :limit OFFSET :offset""")
                .param("realmId", realmId)
                .param("limit", limit)
                .param("offset", offset)
                .query(JdbcUndoStore::run)
                .list();
        return new RunPage(runs, total);
    }

    public List<Run> runsForChange(long realmId, long changeId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + """
                         FROM undo_run r WHERE r.realm_id = :realmId AND r.change_id = :changeId ORDER BY r.id DESC""")
                .param("realmId", realmId)
                .param("changeId", changeId)
                .query(JdbcUndoStore::run)
                .list();
    }

    public List<Run> runsForProblem(long realmId, long problemId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + """
                         FROM undo_run r WHERE r.realm_id = :realmId AND (r.problem_id = :problemId
                             OR r.change_id IN (SELECT p.opened_change_id FROM problem p WHERE p.id = :problemId))
                         ORDER BY r.id DESC""")
                .param("realmId", realmId)
                .param("problemId", problemId)
                .query(JdbcUndoStore::run)
                .list();
    }

    public Optional<Run> madeChange(long realmId, long changeId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + """
                         FROM undo_run r WHERE r.realm_id = :realmId AND r.result_change_id = :changeId
                         ORDER BY r.id DESC LIMIT 1""")
                .param("realmId", realmId)
                .param("changeId", changeId)
                .query(JdbcUndoStore::run)
                .optional();
    }

    public Optional<Run> runningRun(long realmId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM undo_run r WHERE r.realm_id = :realmId AND r.outcome = 'running'")
                .param("realmId", realmId)
                .query(JdbcUndoStore::run)
                .optional();
    }

    public Optional<String> planJson(long realmId, long runId) {
        return jdbc.sql("SELECT plan_json FROM undo_run WHERE id = :id AND realm_id = :realmId")
                .param("id", runId)
                .param("realmId", realmId)
                .query(String.class)
                .optional();
    }

    public List<CanaryAfter> canaryRunsDuring(long realmId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT id, outcome FROM canary_run
                        WHERE realm_id = :realmId AND trigger_kind = 'after-change' AND started_at >= :from
                            AND started_at <= :to
                        ORDER BY id""")
                .param("realmId", realmId)
                .param("from", Timestamps.of(from))
                .param("to", Timestamps.of(to))
                .query((rs, row) -> new CanaryAfter(rs.getLong("id"), rs.getString("outcome")))
                .list();
    }

    public List<Long> problemsClosedBy(long realmId, long changeId) {
        return jdbc.sql("""
                        SELECT p.id FROM problem p
                        WHERE p.realm_id = :realmId AND (p.resolved_change_id = :changeId OR p.resolved_canary_run_id IN
                            (SELECT r.id FROM canary_run r WHERE r.likely_change_id = :changeId))
                        ORDER BY p.id""")
                .param("realmId", realmId)
                .param("changeId", changeId)
                .query(Long.class)
                .list();
    }

    public List<Item> items(long changeId) {
        return jdbc.sql("""
                        SELECT id, seq, category, operation, item_path FROM change_item
                        WHERE change_id = :changeId ORDER BY seq""")
                .param("changeId", changeId)
                .query((rs, row) -> new Item(rs.getLong("id"), rs.getInt("seq"), rs.getString("category"),
                        rs.getString("operation"), rs.getString("item_path")))
                .list();
    }

    public Map<Integer, String> suggestedFixes(long changeId) {
        Map<Integer, String> fixes = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT ci.seq, p.suggested_fix FROM problem_change_item pci
                        JOIN change_item ci ON ci.id = pci.change_item_id
                        JOIN problem p ON p.id = pci.problem_id
                        WHERE ci.change_id = :changeId ORDER BY ci.seq, p.id""")
                .param("changeId", changeId)
                .query(rs -> {
                    fixes.putIfAbsent(rs.getInt("seq"), rs.getString("suggested_fix"));
                });
        return fixes;
    }

    public Map<Integer, List<Long>> problemsOfItems(long changeId) {
        Map<Integer, List<Long>> problems = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT ci.seq, pci.problem_id FROM problem_change_item pci
                        JOIN change_item ci ON ci.id = pci.change_item_id
                        WHERE ci.change_id = :changeId ORDER BY ci.seq, pci.problem_id""")
                .param("changeId", changeId)
                .query(rs -> {
                    problems.computeIfAbsent(rs.getInt("seq"), ignored -> new ArrayList<>()).add(rs.getLong("problem_id"));
                });
        return problems;
    }

    public List<LaterChange> laterChanges(long realmId, long changeId) {
        Map<Long, Instant> times = new LinkedHashMap<>();
        Map<Long, List<String>> paths = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.id, c.detected_at, ci.item_path FROM change c
                        LEFT JOIN change_item ci ON ci.change_id = c.id
                        WHERE c.realm_id = :realmId AND c.id > :changeId ORDER BY c.id, ci.seq""")
                .param("realmId", realmId)
                .param("changeId", changeId)
                .query(rs -> {
                    long id = rs.getLong("id");
                    times.putIfAbsent(id, Timestamps.instant(rs, "detected_at"));
                    List<String> list = paths.computeIfAbsent(id, ignored -> new ArrayList<>());
                    String path = rs.getString("item_path");
                    if (path != null) {
                        list.add(path);
                    }
                });
        List<LaterChange> later = new ArrayList<>();
        times.forEach((id, at) -> later.add(new LaterChange(id, at, paths.get(id))));
        return later;
    }

    private static Run run(ResultSet rs, int row) throws SQLException {
        return new Run(rs.getLong("id"), rs.getLong("realm_id"), rs.getLong("change_id"),
                rs.getObject("problem_id", Long.class), rs.getString("requested_by"), rs.getString("writer_realm"),
                rs.getString("writer_client_id"), rs.getString("plan_digest"), rs.getInt("step_count"),
                Timestamps.instant(rs, "started_at"), Timestamps.instant(rs, "finished_at"), rs.getString("outcome"),
                rs.getObject("result_check_run_id", Long.class), rs.getObject("result_snapshot_id", Long.class),
                rs.getObject("result_change_id", Long.class), rs.getString("result_hash"), rs.getString("check_message"),
                rs.getString("error_message"), rs.getInt("written"), rs.getInt("failed"), rs.getInt("unknown_steps"),
                rs.getInt("not_run"));
    }
}
