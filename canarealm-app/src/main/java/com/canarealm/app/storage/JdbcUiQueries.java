// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.app.storage.UiRows.CanaryRun;
import com.canarealm.app.storage.UiRows.CanaryRuns;
import com.canarealm.app.storage.UiRows.ChangeDetail;
import com.canarealm.app.storage.UiRows.ChangeItem;
import com.canarealm.app.storage.UiRows.ChangePage;
import com.canarealm.app.storage.UiRows.ChangeSummary;
import com.canarealm.app.storage.UiRows.ChangesToday;
import com.canarealm.app.storage.UiRows.ChannelStats;
import com.canarealm.app.storage.UiRows.CheckRun;
import com.canarealm.app.storage.UiRows.Notification;
import com.canarealm.app.storage.UiRows.Problem;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.storage.UiRows.ProblemDetail;
import com.canarealm.app.storage.UiRows.ProblemFilterCounts;
import com.canarealm.app.storage.UiRows.ProblemLink;
import com.canarealm.app.storage.UiRows.ProblemPage;
import com.canarealm.app.storage.UiRows.RealmRow;
import com.canarealm.app.storage.UiRows.Snapshot;
import com.canarealm.app.storage.UiRows.SnapshotCounts;
import com.canarealm.app.storage.UiRows.WhoEvent;
import com.canarealm.core.events.AdminEvent;
import com.canarealm.core.events.WhoLine;
import com.canarealm.core.events.WhoStatus;
import com.canarealm.core.snapshot.ResourceIndex;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

public class JdbcUiQueries {

    public enum ProblemFilter {
        OPEN,
        RESOLVED,
        ACCEPTED,
        ALL
    }

    public static final String CANARY_RULE = "token-canary";

    private static final String PROBLEM_COLUMNS = """
            id, rule_id, subject_key, severity, title, explanation, suggested_fix, state, resolution, resolved_reason,
            opened_change_id, opened_snapshot_id, opened_canary_run_id, opened_at, resolved_change_id, resolved_snapshot_id,
            resolved_canary_run_id, resolved_at, accepted_at, accepted_by, accepted_reason""";

    private static final String RUN_COLUMNS = """
            id, client_id, started_at, finished_at, trigger_kind, outcome, error_kind, error_message, token_lifetime_seconds,
            likely_change_id""";

    private final JdbcClient jdbc;
    private final WhoLines whoLines;

    public JdbcUiQueries(JdbcClient jdbc, JdbcAnalysisStore analysis) {
        this.jdbc = jdbc;
        this.whoLines = new WhoLines(jdbc, analysis);
    }

    public Optional<Long> realmId(URI serverUrl, String realm) {
        return jdbc.sql("SELECT id FROM realm WHERE server_url = :serverUrl AND name = :name")
                .param("serverUrl", serverUrl.toString())
                .param("name", realm)
                .query(Long.class)
                .optional();
    }

    public List<RealmRow> realms(URI serverUrl) {
        return jdbc.sql("SELECT id, server_url, name FROM realm WHERE server_url = :serverUrl ORDER BY id")
                .param("serverUrl", serverUrl.toString())
                .query((rs, row) -> realmRow(rs))
                .list();
    }

    public Optional<RealmRow> realm(long realmId) {
        return realmOf("SELECT id, server_url, name FROM realm WHERE id = :id", realmId);
    }

    public Optional<RealmRow> realmOfProblem(long problemId) {
        return realmOf("SELECT r.id, r.server_url, r.name FROM problem p JOIN realm r ON r.id = p.realm_id WHERE p.id = :id",
                problemId);
    }

    public Optional<RealmRow> realmOfChange(long changeId) {
        return realmOf("SELECT r.id, r.server_url, r.name FROM change c JOIN realm r ON r.id = c.realm_id WHERE c.id = :id",
                changeId);
    }

    public Optional<RealmRow> realmOfUndoRun(long runId) {
        return realmOf("SELECT r.id, r.server_url, r.name FROM undo_run u JOIN realm r ON r.id = u.realm_id WHERE u.id = :id",
                runId);
    }

    private Optional<RealmRow> realmOf(String sql, long id) {
        return jdbc.sql(sql).param("id", id).query((rs, row) -> realmRow(rs)).optional();
    }

    private static RealmRow realmRow(ResultSet rs) throws SQLException {
        return new RealmRow(rs.getLong("id"), rs.getString("server_url"), rs.getString("name"));
    }

    public Optional<CheckRun> lastCheck(long realmId) {
        return checkRun(realmId, "");
    }

    public Optional<CheckRun> lastFinishedCheck(long realmId) {
        return checkRun(realmId, " AND cr.outcome IS NOT NULL");
    }

    private Optional<CheckRun> checkRun(long realmId, String condition) {
        return jdbc.sql("""
                        SELECT cr.id, cr.started_at, cr.finished_at, cr.outcome, cr.snapshot_id, s.hash, cr.error_message
                        FROM check_run cr LEFT JOIN snapshot s ON s.id = cr.snapshot_id
                        WHERE cr.realm_id = :realmId""" + condition + " ORDER BY cr.id DESC LIMIT 1")
                .param("realmId", realmId)
                .query((rs, row) -> new CheckRun(rs.getLong("id"), Timestamps.instant(rs, "started_at"),
                        Timestamps.instant(rs, "finished_at"), rs.getString("outcome"), nullableLong(rs, "snapshot_id"),
                        rs.getString("hash"), rs.getString("error_message")))
                .optional();
    }

    public int failedChecksInARow(long realmId) {
        List<String> outcomes = jdbc.sql("""
                        SELECT outcome FROM check_run WHERE realm_id = :realmId AND outcome IS NOT NULL
                        ORDER BY id DESC LIMIT 100""")
                .param("realmId", realmId)
                .query(String.class)
                .list();
        int failed = 0;
        while (failed < outcomes.size() && outcomes.get(failed).equals("failed")) {
            failed++;
        }
        return failed;
    }

    public SnapshotCounts snapshotCounts(long realmId) {
        int snapshots = count("SELECT COUNT(*) FROM snapshot WHERE realm_id = :realmId", realmId);
        int changes = count("SELECT COUNT(*) FROM change WHERE realm_id = :realmId", realmId);
        Snapshot baseline = jdbc.sql("SELECT id, captured_at, hash FROM snapshot WHERE realm_id = :realmId ORDER BY id LIMIT 1")
                .param("realmId", realmId)
                .query((rs, row) -> snapshot(rs))
                .optional()
                .orElse(null);
        return new SnapshotCounts(snapshots, baseline, changes);
    }

    public ProblemCounts openCounts(long realmId) {
        Map<String, Integer> counts = new HashMap<>();
        jdbc.sql("SELECT severity, COUNT(*) AS n FROM problem WHERE realm_id = :realmId AND state = 'open' GROUP BY severity")
                .param("realmId", realmId)
                .query(rs -> {
                    counts.put(rs.getString("severity"), rs.getInt("n"));
                });
        return new ProblemCounts(counts.getOrDefault("danger", 0), counts.getOrDefault("warning", 0));
    }

    public Map<Long, ProblemCounts> openCountsByRealm() {
        Map<Long, Map<String, Integer>> counts = new HashMap<>();
        jdbc.sql("SELECT realm_id, severity, COUNT(*) AS n FROM problem WHERE state = 'open' GROUP BY realm_id, severity")
                .query(rs -> {
                    counts.computeIfAbsent(rs.getLong("realm_id"), id -> new HashMap<>())
                            .put(rs.getString("severity"), rs.getInt("n"));
                });
        Map<Long, ProblemCounts> result = new HashMap<>();
        counts.forEach((id, bySeverity) -> result.put(id, new ProblemCounts(bySeverity.getOrDefault("danger", 0),
                bySeverity.getOrDefault("warning", 0))));
        return result;
    }

    public ChangesToday changesSince(long realmId, Instant since) {
        return jdbc.sql("""
                        SELECT COUNT(*) AS n, MAX(detected_at) AS latest FROM change
                        WHERE realm_id = :realmId AND detected_at >= :since""")
                .param("realmId", realmId)
                .param("since", Timestamps.of(since))
                .query((rs, row) -> new ChangesToday(rs.getInt("n"), Timestamps.instant(rs, "latest")))
                .single();
    }

    public List<ChannelStats> channelStats(long realmId, Instant since) {
        Map<String, int[]> stats = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT n.channel,
                               SUM(CASE WHEN n.status = 'sent' AND n.sent_at >= :since THEN 1 ELSE 0 END) AS sent,
                               SUM(CASE WHEN n.status = 'pending' THEN 1 ELSE 0 END) AS pending,
                               SUM(CASE WHEN n.status = 'failed' AND n.last_attempt_at >= :since THEN 1 ELSE 0 END) AS failed
                        FROM notification n JOIN problem p ON p.id = n.problem_id
                        WHERE p.realm_id = :realmId GROUP BY n.channel ORDER BY n.channel""")
                .param("realmId", realmId)
                .param("since", Timestamps.of(since))
                .query(rs -> {
                    stats.put(rs.getString("channel"), new int[] {rs.getInt("sent"), rs.getInt("pending"), rs.getInt("failed")});
                });
        return stats.entrySet().stream()
                .map(entry -> new ChannelStats(entry.getKey(), entry.getValue()[0], entry.getValue()[1], entry.getValue()[2]))
                .toList();
    }

    public List<Problem> openProblems(long realmId, int limit) {
        return jdbc.sql("SELECT " + PROBLEM_COLUMNS + " FROM problem WHERE realm_id = :realmId AND state = 'open'"
                        + " ORDER BY CASE WHEN severity = 'danger' THEN 0 ELSE 1 END, id DESC LIMIT :limit")
                .param("realmId", realmId)
                .param("limit", limit)
                .query((rs, row) -> problem(rs))
                .list();
    }

    public ChangePage changes(long realmId, int offset, int limit) {
        int total = count("SELECT COUNT(*) FROM change WHERE realm_id = :realmId", realmId);
        List<ChangeRow> rows = jdbc.sql("""
                        SELECT id, detected_at, previous_snapshot_id, new_snapshot_id, analyzed_at, analysis_error,
                               analysis_attempts
                        FROM change WHERE realm_id = :realmId ORDER BY id DESC LIMIT :limit OFFSET :offset""")
                .param("realmId", realmId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) -> changeRow(rs))
                .list();
        return new ChangePage(summaries(rows), total);
    }

    public Optional<ChangeSummary> change(long realmId, long changeId) {
        return jdbc.sql("""
                        SELECT id, detected_at, previous_snapshot_id, new_snapshot_id, analyzed_at, analysis_error,
                               analysis_attempts
                        FROM change WHERE realm_id = :realmId AND id = :id""")
                .param("realmId", realmId)
                .param("id", changeId)
                .query((rs, row) -> changeRow(rs))
                .optional()
                .map(row -> summaries(List.of(row)).getFirst());
    }

    public Optional<ChangeDetail> changeDetail(long realmId, long changeId) {
        return jdbc.sql("""
                        SELECT c.id, c.detected_at, c.admin_events, c.analysis_note, c.analyzed_at, c.analysis_error,
                               c.analysis_attempts, ps.id AS ps_id, ps.captured_at AS ps_at, ps.hash AS ps_hash,
                               ps.content AS ps_content, ns.id AS ns_id, ns.captured_at AS ns_at, ns.hash AS ns_hash,
                               ns.content AS ns_content
                        FROM change c JOIN snapshot ps ON ps.id = c.previous_snapshot_id
                        JOIN snapshot ns ON ns.id = c.new_snapshot_id
                        WHERE c.realm_id = :realmId AND c.id = :id""")
                .param("realmId", realmId)
                .param("id", changeId)
                .query((rs, row) -> new ChangeDetail(rs.getLong("id"), Timestamps.instant(rs, "detected_at"),
                        new Snapshot(rs.getLong("ps_id"), Timestamps.instant(rs, "ps_at"), rs.getString("ps_hash")),
                        new Snapshot(rs.getLong("ns_id"), Timestamps.instant(rs, "ns_at"), rs.getString("ns_hash")),
                        rs.getString("ps_content"), rs.getString("ns_content"), rs.getString("admin_events"),
                        rs.getString("analysis_note"), rs.getObject("analyzed_at") != null, rs.getString("analysis_error"),
                        rs.getInt("analysis_attempts"), List.of(), List.of(), List.of(), List.of()))
                .optional()
                .map(detail -> {
                    List<ChangeItem> items = items(detail.id(), detail.current().id(), detail.previous().id(), null);
                    Map<String, List<ProblemLink>> problems = problemsOfChanges(List.of(detail.id()));
                    return new ChangeDetail(detail.id(), detail.detectedAt(), detail.previous(), detail.current(),
                            detail.previousContent(), detail.currentContent(), detail.adminEvents(), detail.analysisNote(),
                            detail.analysed(), detail.analysisError(), detail.analysisAttempts(), items,
                            problems.getOrDefault("opened:" + detail.id(), List.of()),
                            problems.getOrDefault("fixed:" + detail.id(), List.of()), runsWithLikelyChange(detail.id()));
                });
    }

    public ProblemFilterCounts problemCounts(long realmId) {
        int[] counts = new int[3];
        jdbc.sql("SELECT state, resolution, COUNT(*) AS n FROM problem WHERE realm_id = :realmId GROUP BY state, resolution")
                .param("realmId", realmId)
                .query(rs -> {
                    String resolution = rs.getString("resolution");
                    if ("open".equals(rs.getString("state"))) {
                        counts[0] += rs.getInt("n");
                    } else if ("accepted".equals(resolution)) {
                        counts[2] += rs.getInt("n");
                    } else {
                        counts[1] += rs.getInt("n");
                    }
                });
        return new ProblemFilterCounts(counts[0], counts[1], counts[2]);
    }

    public ProblemPage problems(long realmId, ProblemFilter filter, int offset, int limit) {
        String where = switch (filter) {
            case OPEN -> " AND state = 'open'";
            case RESOLVED -> " AND state = 'resolved' AND resolution IN ('fixed', 'replaced')";
            case ACCEPTED -> " AND state = 'resolved' AND resolution = 'accepted'";
            case ALL -> "";
        };
        String order = filter == ProblemFilter.OPEN
                ? " ORDER BY CASE WHEN severity = 'danger' THEN 0 ELSE 1 END, id DESC"
                : filter == ProblemFilter.ALL
                        ? " ORDER BY CASE WHEN state = 'open' THEN 0 ELSE 1 END, CASE WHEN state = 'open' AND severity ="
                                + " 'danger' THEN 0 ELSE 1 END, COALESCE(resolved_at, opened_at) DESC, id DESC"
                        : " ORDER BY resolved_at DESC, id DESC";
        int total = jdbc.sql("SELECT COUNT(*) FROM problem WHERE realm_id = :realmId" + where)
                .param("realmId", realmId).query(Long.class).single().intValue();
        List<Problem> problems = jdbc.sql("SELECT " + PROBLEM_COLUMNS + " FROM problem WHERE realm_id = :realmId" + where
                        + order + " LIMIT :limit OFFSET :offset")
                .param("realmId", realmId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) -> problem(rs))
                .list();
        return new ProblemPage(problems, total);
    }

    public Optional<Problem> problem(long realmId, long problemId) {
        return jdbc.sql("SELECT " + PROBLEM_COLUMNS + " FROM problem WHERE realm_id = :realmId AND id = :id")
                .param("realmId", realmId)
                .param("id", problemId)
                .query((rs, row) -> problem(rs))
                .optional();
    }

    public Optional<ProblemDetail> problemDetail(long realmId, long problemId, int maxRuns) {
        return problem(realmId, problemId).map(problem -> {
            List<ChangeItem> causes = List.of();
            ChangeSummary openedBy = null;
            List<String> otherItems = List.of();
            if (problem.openedChangeId() != null) {
                openedBy = change(realmId, problem.openedChangeId()).orElse(null);
                if (openedBy != null) {
                    causes = items(openedBy.id(), openedBy.newSnapshotId(), openedBy.previousSnapshotId(), problem.id());
                    Set<Long> causeIds = new LinkedHashSet<>();
                    causes.forEach(item -> causeIds.add(item.id()));
                    otherItems = jdbc.sql("SELECT id, sentence FROM change_item WHERE change_id = :id ORDER BY seq")
                            .param("id", openedBy.id())
                            .query((rs, row) -> causeIds.contains(rs.getLong("id")) ? null : rs.getString("sentence"))
                            .list().stream().filter(sentence -> sentence != null).toList();
                }
            }
            ChangeSummary fixedBy = problem.resolvedChangeId() == null ? null
                    : change(realmId, problem.resolvedChangeId()).orElse(null);
            CanaryRun openingRun = null;
            ChangeSummary likelyCause = null;
            List<String> likelyCauseWho = List.of();
            CanaryRuns runs = new CanaryRuns(List.of(), 0);
            if (problem.openedCanaryRunId() != null) {
                openingRun = canaryRun(problem.openedCanaryRunId()).orElse(null);
                if (openingRun != null) {
                    runs = runsOfProblem(realmId, openingRun.clientId(), problem, maxRuns);
                    if (openingRun.likelyChangeId() != null) {
                        likelyCause = change(realmId, openingRun.likelyChangeId()).orElse(null);
                        likelyCauseWho = likelyCause == null ? List.of() : firstItemWho(likelyCause);
                    }
                }
            }
            return new ProblemDetail(problem, causes, openedBy, otherItems, fixedBy, openingRun, likelyCause,
                    likelyCauseWho, runs, replacedBy(problem), replaces(problem), earlier(realmId, problem),
                    notifications(problem.id()));
        });
    }

    public List<Notification> notifications(long problemId) {
        return jdbc.sql("""
                        SELECT id, channel, kind, status, attempts, next_attempt_at, last_attempt_at, last_error, sent_at,
                               subject, body
                        FROM notification WHERE problem_id = :problemId
                        ORDER BY CASE WHEN channel = 'mail' THEN 0 ELSE 1 END, channel, id""")
                .param("problemId", problemId)
                .query((rs, row) -> new Notification(rs.getLong("id"), rs.getString("channel"), rs.getString("kind"),
                        rs.getString("status"), rs.getInt("attempts"), Timestamps.instant(rs, "next_attempt_at"),
                        Timestamps.instant(rs, "last_attempt_at"), rs.getString("last_error"),
                        Timestamps.instant(rs, "sent_at"), rs.getString("subject"), rs.getString("body")))
                .list();
    }

    public List<CanaryRun> canaryRuns(long realmId, String clientId, int limit) {
        List<CanaryRun> runs = jdbc.sql("SELECT " + RUN_COLUMNS + " FROM canary_run WHERE realm_id = :realmId"
                        + " AND client_id = :clientId ORDER BY id DESC LIMIT :limit")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .param("limit", limit)
                .query((rs, row) -> canaryRun(rs))
                .list();
        return withDetails(runs);
    }

    public int canaryRunCount(long realmId, String clientId) {
        return jdbc.sql("SELECT COUNT(*) FROM canary_run WHERE realm_id = :realmId AND client_id = :clientId")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .query(Long.class).single().intValue();
    }

    public Optional<Long> lastTokenLifetime(long realmId, String clientId) {
        return jdbc.sql("""
                        SELECT token_lifetime_seconds FROM canary_run
                        WHERE realm_id = :realmId AND client_id = :clientId AND token_lifetime_seconds IS NOT NULL
                        ORDER BY id DESC LIMIT 1""")
                .param("realmId", realmId)
                .param("clientId", clientId)
                .query(Long.class)
                .optional();
    }

    public Optional<Problem> openCanaryProblem(long realmId) {
        return jdbc.sql("SELECT " + PROBLEM_COLUMNS + " FROM problem WHERE realm_id = :realmId AND rule_id = :rule"
                        + " AND state = 'open' ORDER BY id DESC LIMIT 1")
                .param("realmId", realmId)
                .param("rule", CANARY_RULE)
                .query((rs, row) -> problem(rs))
                .optional();
    }

    private Optional<CanaryRun> canaryRun(long runId) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM canary_run WHERE id = :id")
                .param("id", runId)
                .query((rs, row) -> canaryRun(rs))
                .optional()
                .map(run -> withDetails(List.of(run)).getFirst());
    }

    private CanaryRuns runsOfProblem(long realmId, String clientId, Problem problem, int maxRuns) {
        String until = problem.resolvedCanaryRunId() != null ? " AND id <= :untilRun"
                : problem.resolvedAt() != null ? " AND started_at <= :untilTime" : "";
        JdbcClient.StatementSpec countSpec = jdbc.sql("SELECT COUNT(*) FROM canary_run WHERE realm_id = :realmId AND"
                        + " client_id = :clientId AND id >= :fromRun" + until)
                .param("realmId", realmId).param("clientId", clientId).param("fromRun", problem.openedCanaryRunId());
        JdbcClient.StatementSpec listSpec = jdbc.sql("SELECT " + RUN_COLUMNS + " FROM canary_run WHERE realm_id = :realmId"
                        + " AND client_id = :clientId AND id >= :fromRun" + until + " ORDER BY id LIMIT :limit")
                .param("realmId", realmId).param("clientId", clientId).param("fromRun", problem.openedCanaryRunId())
                .param("limit", maxRuns);
        if (problem.resolvedCanaryRunId() != null) {
            countSpec = countSpec.param("untilRun", problem.resolvedCanaryRunId());
            listSpec = listSpec.param("untilRun", problem.resolvedCanaryRunId());
        } else if (problem.resolvedAt() != null) {
            countSpec = countSpec.param("untilTime", Timestamps.of(problem.resolvedAt()));
            listSpec = listSpec.param("untilTime", Timestamps.of(problem.resolvedAt()));
        }
        int total = countSpec.query(Long.class).single().intValue();
        return new CanaryRuns(withDetails(listSpec.query((rs, row) -> canaryRun(rs)).list()), total);
    }

    private List<CanaryRun> runsWithLikelyChange(long changeId) {
        return withDetails(jdbc.sql("SELECT " + RUN_COLUMNS + " FROM canary_run WHERE likely_change_id = :id ORDER BY id")
                .param("id", changeId)
                .query((rs, row) -> canaryRun(rs))
                .list());
    }

    private List<CanaryRun> withDetails(List<CanaryRun> runs) {
        if (runs.isEmpty()) {
            return runs;
        }
        List<Long> ids = runs.stream().map(CanaryRun::id).toList();
        Map<Long, List<String>> failures = new HashMap<>();
        jdbc.sql("SELECT canary_run_id, sentence FROM canary_failure WHERE canary_run_id IN (:ids) ORDER BY canary_run_id, seq")
                .param("ids", ids)
                .query(rs -> {
                    failures.computeIfAbsent(rs.getLong("canary_run_id"), ignored -> new ArrayList<>())
                            .add(rs.getString("sentence"));
                });
        Map<Long, List<ProblemLink>> opened = new HashMap<>();
        jdbc.sql("""
                        SELECT id, severity, title, state, resolution, opened_canary_run_id FROM problem
                        WHERE opened_canary_run_id IN (:ids) ORDER BY id""")
                .param("ids", ids)
                .query(rs -> {
                    opened.computeIfAbsent(rs.getLong("opened_canary_run_id"), ignored -> new ArrayList<>())
                            .add(link(rs));
                });
        return runs.stream().map(run -> new CanaryRun(run.id(), run.clientId(), run.startedAt(), run.finishedAt(),
                run.trigger(), run.outcome(), run.errorKind(), run.errorMessage(), run.lifetimeSeconds(),
                run.likelyChangeId(), failures.getOrDefault(run.id(), List.of()), opened.getOrDefault(run.id(), List.of())))
                .toList();
    }

    private Long replacedBy(Problem problem) {
        if (!"replaced".equals(problem.resolution())) {
            return null;
        }
        String column = problem.resolvedChangeId() != null ? "opened_change_id" : "opened_canary_run_id";
        Long origin = problem.resolvedChangeId() != null ? problem.resolvedChangeId() : problem.resolvedCanaryRunId();
        if (origin == null) {
            return null;
        }
        return jdbc.sql("SELECT id FROM problem WHERE rule_id = :rule AND id <> :id AND " + column + " = :origin"
                        + " ORDER BY CASE WHEN subject_key = :subject THEN 0 ELSE 1 END, id LIMIT 1")
                .param("rule", problem.ruleId())
                .param("id", problem.id())
                .param("origin", origin)
                .param("subject", problem.subjectKey())
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    private List<Long> replaces(Problem problem) {
        String column = problem.openedChangeId() != null ? "resolved_change_id" : "resolved_canary_run_id";
        Long origin = problem.openedChangeId() != null ? problem.openedChangeId() : problem.openedCanaryRunId();
        if (origin == null) {
            return List.of();
        }
        return jdbc.sql("SELECT id FROM problem WHERE rule_id = :rule AND id <> :id AND resolution = 'replaced' AND "
                        + column + " = :origin ORDER BY id")
                .param("rule", problem.ruleId())
                .param("id", problem.id())
                .param("origin", origin)
                .query(Long.class)
                .list();
    }

    private List<ProblemLink> earlier(long realmId, Problem problem) {
        return jdbc.sql("""
                        SELECT id, severity, title, state, resolution FROM problem
                        WHERE realm_id = :realmId AND rule_id = :rule AND subject_key = :subject AND id < :id
                        ORDER BY id DESC LIMIT 5""")
                .param("realmId", realmId)
                .param("rule", problem.ruleId())
                .param("subject", problem.subjectKey())
                .param("id", problem.id())
                .query((rs, row) -> link(rs))
                .list();
    }

    private List<String> firstItemWho(ChangeSummary change) {
        Optional<Long> item = jdbc.sql("""
                        SELECT ci.id FROM change_item ci
                        WHERE ci.change_id = :id
                        ORDER BY CASE WHEN EXISTS (SELECT 1 FROM problem_change_item pci JOIN problem p ON p.id = pci.problem_id
                                 WHERE pci.change_item_id = ci.id AND p.severity = 'danger') THEN 0 ELSE 1 END, ci.seq
                        LIMIT 1""")
                .param("id", change.id())
                .query(Long.class)
                .optional();
        return item.map(id -> whoLines.lines(id, change.newSnapshotId(), change.previousSnapshotId(), 2)).orElse(List.of());
    }

    private List<ChangeItem> items(long changeId, long newSnapshotId, long previousSnapshotId, Long problemId) {
        String filter = problemId == null ? ""
                : " AND ci.id IN (SELECT change_item_id FROM problem_change_item WHERE problem_id = :problemId)";
        JdbcClient.StatementSpec spec = jdbc.sql("""
                        SELECT ci.id, ci.change_id, ci.seq, ci.category, ci.operation, ci.sentence, ci.who_status
                        FROM change_item ci WHERE ci.change_id = :changeId""" + filter + " ORDER BY ci.seq")
                .param("changeId", changeId);
        if (problemId != null) {
            spec = spec.param("problemId", problemId);
        }
        List<ItemRow> rows = spec.query((rs, row) -> new ItemRow(rs.getLong("id"), rs.getLong("change_id"), rs.getInt("seq"),
                        rs.getString("category"), rs.getString("operation"), rs.getString("sentence"),
                        rs.getString("who_status")))
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ProblemLink>> problems = new HashMap<>();
        jdbc.sql("""
                        SELECT pci.change_item_id, p.id, p.severity, p.title, p.state, p.resolution
                        FROM problem_change_item pci JOIN problem p ON p.id = pci.problem_id
                        JOIN change_item ci ON ci.id = pci.change_item_id
                        WHERE ci.change_id = :changeId ORDER BY p.id""")
                .param("changeId", changeId)
                .query(rs -> {
                    problems.computeIfAbsent(rs.getLong("change_item_id"), ignored -> new ArrayList<>()).add(link(rs));
                });
        ResourceIndex index = null;
        List<ChangeItem> items = new ArrayList<>();
        for (ItemRow row : rows) {
            List<AdminEvent> events = whoLines.events(row.id());
            List<WhoEvent> who = new ArrayList<>();
            if (!events.isEmpty()) {
                if (index == null) {
                    index = whoLines.index(newSnapshotId, previousSnapshotId);
                }
                for (AdminEvent event : events) {
                    who.add(new WhoEvent(WhoLine.describe(event, index), WhoLine.eventText(event, index)));
                }
            }
            String unknown = events.isEmpty() ? WhoLines.status(row.whoStatus()).map(WhoStatus::unknownText).orElse(null)
                    : null;
            items.add(new ChangeItem(row.id(), row.changeId(), row.seq(), row.category(), row.operation(), row.sentence(),
                    unknown, who, problems.getOrDefault(row.id(), List.of())));
        }
        return items;
    }

    private List<ChangeSummary> summaries(List<ChangeRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(ChangeRow::id).toList();
        Map<Long, int[]> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT change_id, COUNT(*) AS n,
                               SUM(CASE WHEN category = 'format' THEN 1 ELSE 0 END) AS formats,
                               SUM(CASE WHEN category = 'permission' THEN 1 ELSE 0 END) AS permissions
                        FROM change_item WHERE change_id IN (:ids) GROUP BY change_id""")
                .param("ids", ids)
                .query(rs -> {
                    counts.put(rs.getLong("change_id"), new int[] {rs.getInt("n"), rs.getInt("formats"), rs.getInt("permissions")});
                });
        Map<Long, ItemRow> first = new HashMap<>();
        jdbc.sql("""
                        SELECT ci.id, ci.change_id, ci.seq, ci.category, ci.operation, ci.sentence, ci.who_status,
                               CASE WHEN EXISTS (SELECT 1 FROM problem_change_item pci JOIN problem p ON p.id = pci.problem_id
                                    WHERE pci.change_item_id = ci.id AND p.severity = 'danger') THEN 0 ELSE 1 END AS item_rank
                        FROM change_item ci
                        WHERE ci.change_id IN (:ids) AND (ci.seq = 1 OR EXISTS (SELECT 1 FROM problem_change_item pci
                              JOIN problem p ON p.id = pci.problem_id WHERE pci.change_item_id = ci.id AND p.severity = 'danger'))
                        ORDER BY ci.change_id, item_rank, ci.seq""")
                .param("ids", ids)
                .query(rs -> {
                    first.putIfAbsent(rs.getLong("change_id"), new ItemRow(rs.getLong("id"), rs.getLong("change_id"),
                            rs.getInt("seq"), rs.getString("category"), rs.getString("operation"), rs.getString("sentence"),
                            rs.getString("who_status")));
                });
        Map<String, List<ProblemLink>> problems = problemsOfChanges(ids);
        List<ChangeSummary> summaries = new ArrayList<>();
        for (ChangeRow row : rows) {
            int[] count = counts.getOrDefault(row.id(), new int[3]);
            ItemRow item = first.get(row.id());
            summaries.add(new ChangeSummary(row.id(), row.detectedAt(), row.previousSnapshotId(), row.newSnapshotId(),
                    item == null ? null : item.sentence(), count[0], count[1] > 0, count[2] > 0,
                    item == null ? null : shortWho(item, row), row.analysed(), row.analysisError(), row.analysisAttempts(),
                    problems.getOrDefault("opened:" + row.id(), List.of()),
                    problems.getOrDefault("fixed:" + row.id(), List.of())));
        }
        return summaries;
    }

    private String shortWho(ItemRow item, ChangeRow change) {
        List<AdminEvent> events = whoLines.events(item.id());
        if (events.isEmpty()) {
            return WhoLines.status(item.whoStatus()).map(JdbcUiQueries::unknownShort).orElse("unknown");
        }
        ResourceIndex index = whoLines.index(change.newSnapshotId(), change.previousSnapshotId());
        Set<String> actors = new LinkedHashSet<>();
        events.forEach(event -> actors.add(WhoLine.shortActor(event, index)));
        String firstActor = actors.iterator().next();
        int others = actors.size() - 1;
        return others == 0 ? firstActor : firstActor + " and " + others + (others == 1 ? " other" : " others");
    }

    private static String unknownShort(WhoStatus status) {
        return switch (status) {
            case FOUND, NOT_FOUND -> "unknown: no matching admin event";
            case EVENTS_OFF -> "unknown: admin events are off";
            case EVENTS_WERE_OFF -> "unknown: admin events were off";
            case NOT_READABLE -> "unknown: admin events cannot be read";
            case FAILED -> "unknown: admin events could not be read";
            case NOT_APPLICABLE -> "not looked up";
        };
    }

    private Map<String, List<ProblemLink>> problemsOfChanges(Collection<Long> ids) {
        Map<String, List<ProblemLink>> problems = new HashMap<>();
        jdbc.sql("""
                        SELECT id, severity, title, state, resolution, opened_change_id, resolved_change_id FROM problem
                        WHERE opened_change_id IN (:ids) OR resolved_change_id IN (:ids) ORDER BY id""")
                .param("ids", ids)
                .query(rs -> {
                    ProblemLink link = link(rs);
                    long opened = rs.getLong("opened_change_id");
                    if (!rs.wasNull() && ids.contains(opened)) {
                        problems.computeIfAbsent("opened:" + opened, ignored -> new ArrayList<>()).add(link);
                    }
                    long resolved = rs.getLong("resolved_change_id");
                    if (!rs.wasNull() && ids.contains(resolved) && "fixed".equals(link.resolution())) {
                        problems.computeIfAbsent("fixed:" + resolved, ignored -> new ArrayList<>()).add(link);
                    }
                });
        return problems;
    }

    private int count(String sql, long realmId) {
        return jdbc.sql(sql).param("realmId", realmId).query(Long.class).single().intValue();
    }

    private static ProblemLink link(ResultSet rs) throws SQLException {
        return new ProblemLink(rs.getLong("id"), rs.getString("severity"), rs.getString("title"), rs.getString("state"),
                rs.getString("resolution"));
    }

    private static Snapshot snapshot(ResultSet rs) throws SQLException {
        return new Snapshot(rs.getLong("id"), Timestamps.instant(rs, "captured_at"), rs.getString("hash"));
    }

    private static ChangeRow changeRow(ResultSet rs) throws SQLException {
        return new ChangeRow(rs.getLong("id"), Timestamps.instant(rs, "detected_at"), rs.getLong("previous_snapshot_id"),
                rs.getLong("new_snapshot_id"), rs.getObject("analyzed_at") != null, rs.getString("analysis_error"),
                rs.getInt("analysis_attempts"));
    }

    private static CanaryRun canaryRun(ResultSet rs) throws SQLException {
        return new CanaryRun(rs.getLong("id"), rs.getString("client_id"), Timestamps.instant(rs, "started_at"),
                Timestamps.instant(rs, "finished_at"), rs.getString("trigger_kind"), rs.getString("outcome"),
                rs.getString("error_kind"), rs.getString("error_message"), nullableLong(rs, "token_lifetime_seconds"),
                nullableLong(rs, "likely_change_id"), List.of(), List.of());
    }

    private static Problem problem(ResultSet rs) throws SQLException {
        return new Problem(rs.getLong("id"), rs.getString("rule_id"), rs.getString("subject_key"), rs.getString("severity"),
                rs.getString("title"), rs.getString("explanation"), rs.getString("suggested_fix"), rs.getString("state"),
                rs.getString("resolution"), rs.getString("resolved_reason"), nullableLong(rs, "opened_change_id"),
                nullableLong(rs, "opened_snapshot_id"), nullableLong(rs, "opened_canary_run_id"),
                Timestamps.instant(rs, "opened_at"), nullableLong(rs, "resolved_change_id"),
                nullableLong(rs, "resolved_snapshot_id"), nullableLong(rs, "resolved_canary_run_id"),
                Timestamps.instant(rs, "resolved_at"), Timestamps.instant(rs, "accepted_at"), rs.getString("accepted_by"),
                rs.getString("accepted_reason"));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private record ChangeRow(long id, Instant detectedAt, long previousSnapshotId, long newSnapshotId, boolean analysed,
            String analysisError, int analysisAttempts) {
    }

    private record ItemRow(long id, long changeId, int seq, String category, String operation, String sentence,
            String whoStatus) {
    }
}
