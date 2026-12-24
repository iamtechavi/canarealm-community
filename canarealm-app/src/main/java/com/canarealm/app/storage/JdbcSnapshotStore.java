// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.SavedSnapshot;
import com.canarealm.core.snapshot.SnapshotStore;
import com.canarealm.core.snapshot.StoredSnapshot;
import java.net.URI;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.transaction.support.TransactionTemplate;

public class JdbcSnapshotStore implements SnapshotStore {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcSnapshotStore(JdbcClient jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public long realmId(URI serverUrl, String realm, Instant now) {
        String url = serverUrl.toString();
        Optional<Long> existing = findRealm(url, realm);
        if (existing.isPresent()) {
            return existing.get();
        }
        try {
            return insert(jdbc.sql("INSERT INTO realm (server_url, name, created_at) VALUES (:serverUrl, :name, :createdAt)")
                    .param("serverUrl", url)
                    .param("name", realm)
                    .param("createdAt", timestamp(now)));
        } catch (DuplicateKeyException e) {
            return findRealm(url, realm).orElseThrow(() -> e);
        }
    }

    @Override
    public Optional<StoredSnapshot> latestSnapshot(long realmId) {
        return jdbc.sql("SELECT id, realm_id, captured_at, hash FROM snapshot WHERE realm_id = :realmId ORDER BY id DESC LIMIT 1")
                .param("realmId", realmId)
                .query((rs, row) -> new StoredSnapshot(rs.getLong("id"), rs.getLong("realm_id"),
                        Timestamps.instant(rs, "captured_at"), rs.getString("hash")))
                .optional();
    }

    @Override
    public SavedSnapshot saveSnapshot(long realmId, Instant capturedAt, CanonicalSnapshot snapshot, Long previousSnapshotId) {
        return transactions.execute(status -> {
            long snapshotId = insert(jdbc.sql("""
                            INSERT INTO snapshot (realm_id, captured_at, hash, content)
                            VALUES (:realmId, :capturedAt, :hash, :content)""")
                    .param("realmId", realmId)
                    .param("capturedAt", timestamp(capturedAt))
                    .param("hash", snapshot.hash())
                    .param("content", snapshot.json()));
            if (previousSnapshotId == null) {
                return new SavedSnapshot(snapshotId, null);
            }
            long changeId = insert(jdbc.sql("""
                            INSERT INTO change (realm_id, previous_snapshot_id, new_snapshot_id, detected_at)
                            VALUES (:realmId, :previousSnapshotId, :newSnapshotId, :detectedAt)""")
                    .param("realmId", realmId)
                    .param("previousSnapshotId", previousSnapshotId)
                    .param("newSnapshotId", snapshotId)
                    .param("detectedAt", timestamp(capturedAt)));
            return new SavedSnapshot(snapshotId, changeId);
        });
    }

    @Override
    public Optional<String> snapshotContent(long snapshotId) {
        return jdbc.sql("SELECT content FROM snapshot WHERE id = :id")
                .param("id", snapshotId)
                .query(String.class)
                .optional();
    }

    @Override
    public long startCheckRun(long realmId, Instant startedAt) {
        return insert(jdbc.sql("INSERT INTO check_run (realm_id, started_at) VALUES (:realmId, :startedAt)")
                .param("realmId", realmId)
                .param("startedAt", timestamp(startedAt)));
    }

    @Override
    public void finishCheckRun(long checkRunId, Instant finishedAt, CheckOutcome outcome, Long snapshotId,
            String errorMessage) {
        int updated = jdbc.sql("""
                        UPDATE check_run
                        SET finished_at = :finishedAt, outcome = :outcome, snapshot_id = :snapshotId, error_message = :errorMessage
                        WHERE id = :id""")
                .param("finishedAt", timestamp(finishedAt))
                .param("outcome", outcome.code())
                .param("snapshotId", snapshotId, Types.BIGINT)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("id", checkRunId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("check run " + checkRunId + " does not exist");
        }
    }

    private Optional<Long> findRealm(String serverUrl, String realm) {
        return jdbc.sql("SELECT id FROM realm WHERE server_url = :serverUrl AND name = :name")
                .param("serverUrl", serverUrl)
                .param("name", realm)
                .query(Long.class)
                .optional();
    }

    private static long insert(StatementSpec statement) {
        return Inserts.id(statement);
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return Timestamps.of(instant);
    }
}
