// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
public class StorageConfiguration {

    @Bean
    JdbcSnapshotStore snapshotStore(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcSnapshotStore(jdbc, new TransactionTemplate(transactionManager));
    }

    @Bean
    JdbcAnalysisStore analysisStore(JdbcClient jdbc, JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        return new JdbcAnalysisStore(jdbc, jdbcTemplate, new TransactionTemplate(transactionManager));
    }

    @Bean
    JdbcCanaryStore canaryStore(JdbcClient jdbc, PlatformTransactionManager transactionManager, JdbcSnapshotStore snapshots,
            JdbcAnalysisStore analysis) {
        return new JdbcCanaryStore(jdbc, new TransactionTemplate(transactionManager), snapshots, analysis);
    }

    @Bean
    JdbcUiQueries uiQueries(JdbcClient jdbc, JdbcAnalysisStore analysis) {
        return new JdbcUiQueries(jdbc, analysis);
    }

    @Bean
    JdbcUndoStore undoStore(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        return new JdbcUndoStore(jdbc, new TransactionTemplate(transactionManager));
    }

    @Bean
    JdbcNotificationOutbox notificationOutbox(JdbcClient jdbc) {
        return new JdbcNotificationOutbox(jdbc);
    }

    @Bean
    JdbcAppState appState(JdbcClient jdbc) {
        return new JdbcAppState(jdbc);
    }
}
