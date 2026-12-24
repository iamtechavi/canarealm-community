// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.events.AdminEvent;
import com.canarealm.core.events.WhoLine;
import com.canarealm.core.events.WhoStatus;
import com.canarealm.core.snapshot.ResourceIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

final class WhoLines {

    private final JdbcClient jdbc;
    private final JdbcAnalysisStore analysis;

    WhoLines(JdbcClient jdbc, JdbcAnalysisStore analysis) {
        this.jdbc = jdbc;
        this.analysis = analysis;
    }

    List<AdminEvent> events(long itemId) {
        return jdbc.sql("""
                        SELECT ce.event_id, ce.event_time, ce.operation_type, ce.resource_type, ce.resource_path,
                               ce.auth_realm_id, ce.auth_client_id
                        FROM change_item_event cie JOIN change_event ce ON ce.id = cie.change_event_id
                        WHERE cie.change_item_id = :itemId ORDER BY ce.event_time DESC, ce.id""")
                .param("itemId", itemId)
                .query((rs, row) -> new AdminEvent(rs.getString("event_id"), Timestamps.instant(rs, "event_time"),
                        rs.getString("operation_type"), rs.getString("resource_type"), rs.getString("resource_path"),
                        rs.getString("auth_realm_id"), rs.getString("auth_client_id"), null, null))
                .list();
    }

    ResourceIndex index(long newSnapshotId, long previousSnapshotId) {
        return analysis.resourceIndex(newSnapshotId).withFallback(analysis.resourceIndex(previousSnapshotId));
    }

    List<String> lines(long itemId, long newSnapshotId, long previousSnapshotId, int maxEvents) {
        List<AdminEvent> events = events(itemId);
        if (events.isEmpty()) {
            return jdbc.sql("SELECT who_status FROM change_item WHERE id = :id").param("id", itemId).query(String.class)
                    .optional().flatMap(WhoLines::status).filter(status -> status != WhoStatus.FOUND)
                    .map(status -> List.of(status.unknownText())).orElse(List.of());
        }
        ResourceIndex index = index(newSnapshotId, previousSnapshotId);
        List<String> lines = new ArrayList<>();
        events.stream().limit(maxEvents).forEach(event -> lines.addAll(WhoLine.lines(event, index)));
        return lines;
    }

    static Optional<WhoStatus> status(String code) {
        try {
            return Optional.of(WhoStatus.valueOf(code.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
