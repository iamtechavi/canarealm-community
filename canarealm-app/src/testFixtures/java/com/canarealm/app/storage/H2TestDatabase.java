// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

public final class H2TestDatabase implements AutoCloseable {

    private final JdbcClient jdbc;
    private final JdbcSnapshotStore store;
    private final JdbcAnalysisStore analysisStore;
    private final JdbcNotificationOutbox outbox;
    private final JdbcCanaryStore canaryStore;
    private final JdbcUndoStore undoStore;
    private final JdbcAppState appState;
    private final TransactionTemplate transactions;

    public H2TestDatabase() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:canarealm-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc = JdbcClient.create(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        store = new JdbcSnapshotStore(jdbc, transactions);
        analysisStore = new JdbcAnalysisStore(jdbc, new JdbcTemplate(dataSource), transactions);
        outbox = new JdbcNotificationOutbox(jdbc);
        canaryStore = new JdbcCanaryStore(jdbc, transactions, store, analysisStore);
        undoStore = new JdbcUndoStore(jdbc, transactions);
        appState = new JdbcAppState(jdbc);
    }

    public JdbcAppState appState() {
        return appState;
    }

    public JdbcUndoStore undoStore() {
        return undoStore;
    }

    public TransactionTemplate transactions() {
        return transactions;
    }

    public JdbcCanaryStore canaryStore() {
        return canaryStore;
    }

    public JdbcClient jdbc() {
        return jdbc;
    }

    public JdbcSnapshotStore store() {
        return store;
    }

    public JdbcAnalysisStore analysisStore() {
        return analysisStore;
    }

    public JdbcNotificationOutbox outbox() {
        return outbox;
    }

    public long count(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
    }

    @Override
    public void close() {
        jdbc.sql("SHUTDOWN").update();
    }
}
