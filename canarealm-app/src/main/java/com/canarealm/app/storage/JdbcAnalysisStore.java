// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.analysis.AnalysisStore;
import com.canarealm.core.analysis.ChangeAnalysis;
import com.canarealm.core.analysis.NewProblem;
import com.canarealm.core.analysis.ResolvedProblem;
import com.canarealm.core.describe.ChangeItem;
import com.canarealm.core.describe.Names;
import com.canarealm.core.events.AdminEvent;
import com.canarealm.core.events.AttributedItem;
import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalPath;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.StoredChange;
import com.canarealm.core.snapshot.StoredSnapshot;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

public class JdbcAnalysisStore implements AnalysisStore {

    private static final int RESOURCE_ID_LENGTH = 255;
    private static final int PATH_LENGTH = 4000;
    private static final int SHORT_TEXT = 64;
    private static final int RESOURCE_PATH_LENGTH = 2048;
    private static final String ACCEPTED_REASON = "it was accepted with canarealm.problems.accepted";
    public static final String ACCEPTED_BY_SETTING = "canarealm.problems.accepted";

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final TransactionTemplate transactions;
    private final ProblemRows problemRows;

    public JdbcAnalysisStore(JdbcClient jdbc, JdbcTemplate batch, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.transactions = transactions;
        this.problemRows = new ProblemRows(jdbc);
    }

    @Override
    public Optional<Instant> lastSuccessfulCheckStart(long realmId, long beforeCheckRunId) {
        return jdbc.sql("""
                        SELECT started_at FROM check_run
                        WHERE realm_id = :realmId AND id < :id AND outcome IN ('changed', 'unchanged')
                        ORDER BY id DESC LIMIT 1""")
                .param("realmId", realmId)
                .param("id", beforeCheckRunId)
                .query((rs, row) -> Timestamps.instant(rs, "started_at"))
                .optional();
    }

    @Override
    public ResourceIndex resourceIndex(long snapshotId) {
        Map<String, List<String>> paths = new HashMap<>();
        jdbc.sql("SELECT resource_id, canonical_path FROM snapshot_resource WHERE snapshot_id = :snapshotId")
                .param("snapshotId", snapshotId)
                .query(rs -> {
                    paths.put(rs.getString("resource_id"), CanonicalPath.segments(rs.getString("canonical_path")));
                });
        return new ResourceIndex(paths);
    }

    @Override
    public void saveResourceIndex(long snapshotId, ResourceIndex index) {
        List<Object[]> rows = new ArrayList<>();
        index.paths().forEach((id, path) -> {
            String pointer = CanonicalPath.pointer(path);
            if (id.length() <= RESOURCE_ID_LENGTH && pointer.length() <= PATH_LENGTH) {
                rows.add(new Object[] {snapshotId, id, pointer});
            }
        });
        transactions.executeWithoutResult(status -> {
            jdbc.sql("DELETE FROM snapshot_resource WHERE snapshot_id = :snapshotId").param("snapshotId", snapshotId).update();
            batch.batchUpdate("INSERT INTO snapshot_resource (snapshot_id, resource_id, canonical_path) VALUES (?, ?, ?)", rows);
        });
    }

    @Override
    public List<OpenProblem> openProblems(long realmId) {
        Map<Long, List<String>> causes = new HashMap<>();
        jdbc.sql("""
                        SELECT pci.problem_id, ci.item_path FROM problem_change_item pci
                        JOIN change_item ci ON ci.id = pci.change_item_id
                        JOIN problem p ON p.id = pci.problem_id
                        WHERE p.realm_id = :realmId AND p.state = 'open'
                        ORDER BY ci.seq""")
                .param("realmId", realmId)
                .query(rs -> {
                    causes.computeIfAbsent(rs.getLong("problem_id"), ignored -> new ArrayList<>())
                            .add(rs.getString("item_path"));
                });
        return jdbc.sql("""
                        SELECT id, rule_id, subject_key, severity, title, resolve_data, opened_change_id, opened_snapshot_id,
                               opened_at
                        FROM problem WHERE realm_id = :realmId AND state = 'open' ORDER BY id""")
                .param("realmId", realmId)
                .query((rs, row) -> new OpenProblem(rs.getLong("id"), rs.getString("rule_id"), rs.getString("subject_key"),
                        Severity.fromCode(rs.getString("severity")), rs.getString("title"),
                        CanonicalJson.parse(rs.getString("resolve_data")), rs.getLong("opened_change_id"),
                        rs.getLong("opened_snapshot_id"), Timestamps.instant(rs, "opened_at"),
                        causes.getOrDefault(rs.getLong("id"), List.of())))
                .list();
    }

    @Override
    public void save(ChangeAnalysis analysis) {
        transactions.executeWithoutResult(status -> {
            jdbc.sql("""
                            UPDATE change SET analyzed_at = :analyzedAt, admin_events = :adminEvents,
                                analysis_note = :note, analysis_error = NULL
                            WHERE id = :id""")
                    .param("analyzedAt", Timestamps.of(analysis.analyzedAt()))
                    .param("adminEvents", analysis.adminEvents().code())
                    .param("note", analysis.note(), Types.VARCHAR)
                    .param("id", analysis.changeId())
                    .update();
            Map<Integer, Long> itemIds = saveItems(analysis);
            for (OpenProblem moved : analysis.moved()) {
                jdbc.sql("""
                                UPDATE problem SET subject_key = :subjectKey, resolve_data = :resolveData
                                WHERE id = :id AND state = 'open'""")
                        .param("subjectKey", moved.subjectKey())
                        .param("resolveData", CanonicalJson.write(moved.resolveData()))
                        .param("id", moved.id())
                        .update();
            }
            for (ResolvedProblem resolved : analysis.resolved()) {
                int updated = problemRows.resolve(resolved.problem().id(), resolved.kind().code(), resolved.reason(),
                        analysis.changeId(), analysis.snapshotId(), null, analysis.analyzedAt());
                if (updated == 1) {
                    problemRows.queue(resolved.problem().id(), resolved.notifications(), analysis.analyzedAt());
                }
            }
            for (NewProblem problem : analysis.opened()) {
                long problemId = problemRows.insert(analysis.realmId(), problem.finding(), analysis.changeId(),
                        analysis.snapshotId(), null, analysis.analyzedAt());
                for (Integer seq : problem.itemSeqs()) {
                    Long itemId = itemIds.get(seq);
                    if (itemId != null) {
                        jdbc.sql("INSERT INTO problem_change_item (problem_id, change_item_id) VALUES (:problemId, :itemId)")
                                .param("problemId", problemId)
                                .param("itemId", itemId)
                                .update();
                    }
                }
                problemRows.queue(problemId, problem.notifications(), analysis.analyzedAt());
            }
        });
    }

    @Override
    public int analysisFailed(long changeId, Instant failedAt, String error) {
        jdbc.sql("""
                        UPDATE change SET analyzed_at = :analyzedAt, analysis_error = :error,
                            analysis_attempts = analysis_attempts + 1
                        WHERE id = :id""")
                .param("analyzedAt", Timestamps.of(failedAt))
                .param("error", Names.truncate(error, 2000))
                .param("id", changeId)
                .update();
        return jdbc.sql("SELECT analysis_attempts FROM change WHERE id = :id").param("id", changeId)
                .query(Integer.class).optional().orElse(0);
    }

    @Override
    public List<Long> pendingChanges(long realmId, int maxAttempts) {
        return jdbc.sql("""
                        SELECT id FROM change
                        WHERE realm_id = :realmId AND (analyzed_at IS NULL OR analysis_error IS NOT NULL)
                          AND analysis_attempts < :maxAttempts
                        ORDER BY id""")
                .param("realmId", realmId)
                .param("maxAttempts", maxAttempts)
                .query(Long.class)
                .list();
    }

    @Override
    public Optional<StoredChange> storedChange(long changeId) {
        Optional<StoredChange> change = jdbc.sql("""
                        SELECT c.id, c.realm_id, c.new_snapshot_id, ns.captured_at, ns.content, ps.id AS previous_id,
                               ps.realm_id AS previous_realm_id, ps.captured_at AS previous_captured_at,
                               ps.hash AS previous_hash, ps.content AS previous_content
                        FROM change c
                        JOIN snapshot ns ON ns.id = c.new_snapshot_id
                        JOIN snapshot ps ON ps.id = c.previous_snapshot_id
                        WHERE c.id = :id""")
                .param("id", changeId)
                .query((rs, row) -> new StoredChange(rs.getLong("realm_id"), 0, null, rs.getLong("new_snapshot_id"),
                        rs.getLong("id"), Timestamps.instant(rs, "captured_at"),
                        new StoredSnapshot(rs.getLong("previous_id"), rs.getLong("previous_realm_id"),
                                Timestamps.instant(rs, "previous_captured_at"), rs.getString("previous_hash")),
                        rs.getString("previous_content"), rs.getString("content"), ResourceIndex.empty()))
                .optional();
        return change.map(found -> {
            CheckRun run = checkRun(found);
            return new StoredChange(found.realmId(), run.id(), run.startedAt(), found.snapshotId(), found.changeId(),
                    found.capturedAt(), found.previous(), found.previousContent(), found.content(),
                    resourceIndex(found.snapshotId()));
        });
    }

    private CheckRun checkRun(StoredChange change) {
        return jdbc.sql("""
                        SELECT id, started_at FROM check_run
                        WHERE realm_id = :realmId AND (snapshot_id = :snapshotId OR (outcome IS NULL AND started_at <= :capturedAt))
                        ORDER BY CASE WHEN snapshot_id = :snapshotId THEN 0 ELSE 1 END, id DESC
                        LIMIT 1""")
                .param("realmId", change.realmId())
                .param("snapshotId", change.snapshotId())
                .param("capturedAt", Timestamps.of(change.capturedAt()))
                .query((rs, row) -> new CheckRun(rs.getLong("id"), Timestamps.instant(rs, "started_at")))
                .optional()
                .orElse(new CheckRun(0, change.capturedAt()));
    }

    private record CheckRun(long id, Instant startedAt) {
    }

    @Override
    public List<Long> acceptProblems(long realmId, Collection<Long> problemIds, Instant acceptedAt) {
        List<Long> accepted = new ArrayList<>();
        transactions.executeWithoutResult(status -> {
            for (Long id : problemIds) {
                int updated = problemRows.accept(id, realmId, ACCEPTED_REASON, ACCEPTED_BY_SETTING, null, acceptedAt);
                if (updated == 1) {
                    accepted.add(id);
                }
            }
        });
        return accepted;
    }

    public boolean acceptProblem(long realmId, long problemId, String acceptedBy, String reason, Instant acceptedAt) {
        Boolean accepted = transactions.execute(status -> {
            List<String> state = jdbc.sql("SELECT state FROM problem WHERE id = :id AND realm_id = :realmId FOR UPDATE")
                    .param("id", problemId)
                    .param("realmId", realmId)
                    .query(String.class)
                    .list();
            return !state.isEmpty() && state.getFirst().equals("open")
                    && problemRows.accept(problemId, realmId, "it was accepted in Canarealm by " + acceptedBy, acceptedBy,
                            reason, acceptedAt) == 1;
        });
        return Boolean.TRUE.equals(accepted);
    }

    private Map<Integer, Long> saveItems(ChangeAnalysis analysis) {
        Map<Integer, Long> itemIds = new LinkedHashMap<>();
        Map<String, Long> eventIds = new HashMap<>();
        for (AttributedItem attributed : analysis.items()) {
            ChangeItem item = attributed.item();
            long itemId = Inserts.id(jdbc.sql("""
                            INSERT INTO change_item (change_id, seq, category, operation, item_path, before_json, after_json,
                                sentence, who_status)
                            VALUES (:changeId, :seq, :category, :operation, :path, :before, :after, :sentence, :who)""")
                    .param("changeId", analysis.changeId())
                    .param("seq", attributed.seq())
                    .param("category", item.category().code())
                    .param("operation", item.kind().code())
                    .param("path", item.pointer())
                    .param("before", json(item.before()), Types.VARCHAR)
                    .param("after", json(item.after()), Types.VARCHAR)
                    .param("sentence", Names.truncate(item.sentence(), 2000))
                    .param("who", attributed.who().code()));
            itemIds.put(attributed.seq(), itemId);
            for (AdminEvent event : attributed.events()) {
                Long eventId = eventIds.get(event.id());
                if (eventId == null) {
                    eventId = insertEvent(analysis.changeId(), event);
                    eventIds.put(event.id(), eventId);
                }
                jdbc.sql("INSERT INTO change_item_event (change_item_id, change_event_id) VALUES (:itemId, :eventId)")
                        .param("itemId", itemId)
                        .param("eventId", eventId)
                        .update();
            }
        }
        return itemIds;
    }

    private long insertEvent(long changeId, AdminEvent event) {
        return Inserts.id(jdbc.sql("""
                        INSERT INTO change_event (change_id, event_id, event_time, operation_type, resource_type,
                            resource_path, auth_realm_id, auth_client_id, auth_user_id, auth_ip_address)
                        VALUES (:changeId, :eventId, :time, :operation, :resourceType, :resourcePath, :realmId, :clientId,
                            :userId, :ipAddress)""")
                .param("changeId", changeId)
                .param("eventId", cut(event.id(), SHORT_TEXT))
                .param("time", Timestamps.of(event.time()))
                .param("operation", cut(event.operationType(), 32))
                .param("resourceType", cut(event.resourceType(), SHORT_TEXT), Types.VARCHAR)
                .param("resourcePath", cut(event.resourcePath(), RESOURCE_PATH_LENGTH), Types.VARCHAR)
                .param("realmId", cut(event.authRealmId(), SHORT_TEXT), Types.VARCHAR)
                .param("clientId", cut(event.authClientId(), SHORT_TEXT), Types.VARCHAR)
                .param("userId", cut(event.authUserId(), SHORT_TEXT), Types.VARCHAR)
                .param("ipAddress", cut(event.authIpAddress(), SHORT_TEXT), Types.VARCHAR));
    }

    private static String json(JsonNode node) {
        return node == null || node.isMissingNode() ? null : CanonicalJson.write(node);
    }

    private static String cut(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }
}
