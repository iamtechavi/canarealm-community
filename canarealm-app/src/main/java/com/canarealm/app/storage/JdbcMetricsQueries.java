// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

public class JdbcMetricsQueries {

    public record RealmRef(long id, String name) {
    }

    public record ChannelCounts(String channel, long sent, long failed, long pending) {
    }

    public record RunCount(String realm, String outcome, long count) {
    }

    private final JdbcClient jdbc;

    public JdbcMetricsQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<RealmRef> realms(URI serverUrl) {
        return jdbc.sql("SELECT id, name FROM realm WHERE server_url = :serverUrl ORDER BY id")
                .param("serverUrl", serverUrl.toString())
                .query((rs, row) -> new RealmRef(rs.getLong("id"), rs.getString("name")))
                .list();
    }

    public Optional<Instant> lastSuccessfulCheck(long realmId) {
        return jdbc.sql("""
                        SELECT finished_at FROM check_run
                        WHERE realm_id = :realmId AND outcome IN ('unchanged', 'changed') AND finished_at IS NOT NULL
                        ORDER BY id DESC LIMIT 1""")
                .param("realmId", realmId)
                .query((rs, row) -> Timestamps.instant(rs, "finished_at"))
                .optional();
    }

    public long changeCount(long realmId) {
        return jdbc.sql("SELECT COUNT(*) FROM change WHERE realm_id = :realmId")
                .param("realmId", realmId)
                .query(Long.class)
                .single();
    }

    public Map<Long, long[]> openCounts(URI serverUrl) {
        Map<Long, long[]> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT p.realm_id, p.severity, COUNT(*) AS n FROM problem p JOIN realm r ON r.id = p.realm_id
                        WHERE r.server_url = :serverUrl AND p.state = 'open'
                        GROUP BY p.realm_id, p.severity""")
                .param("serverUrl", serverUrl.toString())
                .query(rs -> {
                    long[] bySeverity = counts.computeIfAbsent(rs.getLong("realm_id"), id -> new long[2]);
                    bySeverity["danger".equals(rs.getString("severity")) ? 0 : 1] += rs.getLong("n");
                });
        return counts;
    }

    public List<ChannelCounts> notificationCounts(URI serverUrl) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT n.channel, n.status, COUNT(*) AS total FROM notification n
                        JOIN problem p ON p.id = n.problem_id JOIN realm r ON r.id = p.realm_id
                        WHERE r.server_url = :serverUrl
                        GROUP BY n.channel, n.status
                        ORDER BY n.channel""")
                .param("serverUrl", serverUrl.toString())
                .query(rs -> {
                    long[] byStatus = counts.computeIfAbsent(rs.getString("channel"), channel -> new long[3]);
                    switch (rs.getString("status")) {
                        case "sent" -> byStatus[0] += rs.getLong("total");
                        case "failed" -> byStatus[1] += rs.getLong("total");
                        default -> byStatus[2] += rs.getLong("total");
                    }
                });
        List<ChannelCounts> result = new ArrayList<>();
        counts.forEach((channel, byStatus) -> result.add(new ChannelCounts(channel, byStatus[0], byStatus[1],
                byStatus[2])));
        return result;
    }

    public Optional<Long> latestSnapshotId(long realmId) {
        return jdbc.sql("SELECT id FROM snapshot WHERE realm_id = :realmId ORDER BY id DESC LIMIT 1")
                .param("realmId", realmId)
                .query(Long.class)
                .optional();
    }

    public long snapshotBytes(long snapshotId) {
        return jdbc.sql("SELECT content FROM snapshot WHERE id = :id")
                .param("id", snapshotId)
                .query(String.class)
                .optional()
                .map(content -> (long) content.getBytes(StandardCharsets.UTF_8).length)
                .orElse(0L);
    }

    public List<RunCount> finishedUndoRuns(URI serverUrl) {
        return jdbc.sql("""
                        SELECT r.name, u.outcome, COUNT(*) AS total FROM undo_run u JOIN realm r ON r.id = u.realm_id
                        WHERE r.server_url = :serverUrl AND u.outcome <> 'running'
                        GROUP BY r.name, u.outcome
                        ORDER BY r.name, u.outcome""")
                .param("serverUrl", serverUrl.toString())
                .query((rs, row) -> new RunCount(rs.getString("name"), rs.getString("outcome"), rs.getLong("total")))
                .list();
    }
}
