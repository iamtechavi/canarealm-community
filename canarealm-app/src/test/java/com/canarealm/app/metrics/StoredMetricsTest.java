// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.canarealm.app.storage.JdbcMetricsQueries;
import com.canarealm.app.storage.JdbcMetricsQueries.ChannelCounts;
import com.canarealm.app.storage.JdbcMetricsQueries.RealmRef;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class StoredMetricsTest {

    private static final URI SERVER = URI.create("http://localhost:8180");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final JdbcMetricsQueries queries = mock(JdbcMetricsQueries.class);

    @Test
    void aSecondRefreshUpdatesTheValuesWithoutRegisteringTheMetersAgain() {
        when(queries.realms(SERVER)).thenReturn(List.of(new RealmRef(1, "shop")));
        when(queries.openCounts(SERVER)).thenReturn(Map.of(1L, new long[] {2, 1}))
                .thenReturn(Map.of(1L, new long[] {0, 1}));
        when(queries.lastSuccessfulCheck(1)).thenReturn(Optional.of(Instant.parse("2026-12-30T10:00:00Z")))
                .thenReturn(Optional.of(Instant.parse("2026-12-30T10:05:00Z")));
        when(queries.changeCount(1)).thenReturn(5L, 6L);
        when(queries.latestSnapshotId(1)).thenReturn(Optional.of(10L)).thenReturn(Optional.of(11L));
        when(queries.snapshotBytes(10)).thenReturn(112L);
        when(queries.snapshotBytes(11)).thenReturn(140L);
        when(queries.notificationCounts(SERVER)).thenReturn(List.of(new ChannelCounts("mail", 3, 1, 0)))
                .thenReturn(List.of(new ChannelCounts("mail", 4, 1, 2)));
        StoredMetrics metrics = new StoredMetrics(queries, SERVER, Set.of("mail"));

        List<String> repeated = MeterRegistrations.repeated(() -> {
            metrics.bindTo(registry);
            metrics.refresh();
            metrics.refresh();
        });

        assertThat(repeated).isEmpty();
        assertThat(registry.get("canarealm.changes").tags("realm", "shop").functionCounter().count()).isEqualTo(6);
        assertThat(registry.get("canarealm.alerts.sent").tags("channel", "mail").functionCounter().count()).isEqualTo(4);
        assertThat(registry.get("canarealm.alerts.failed").tags("channel", "mail").functionCounter().count())
                .isEqualTo(1);
        assertThat(registry.get("canarealm.alerts.pending").tags("channel", "mail").gauge().value()).isEqualTo(2);
        assertThat(registry.get("canarealm.problems.open").tags("severity", "danger").gauge().value()).isZero();
        assertThat(registry.get("canarealm.problems.open").tags("severity", "warning").gauge().value()).isEqualTo(1);
        assertThat(registry.get("canarealm.check.last.success.timestamp").gauge().value()).isEqualTo(1798625100.0);
        assertThat(registry.get("canarealm.snapshot.size").gauge().value()).isEqualTo(140);
        assertThat(registry.get("canarealm.alerts.sent").functionCounters()).hasSize(1);
    }

    @Test
    void aRepeatedRegistrationIsSeenByTheCheck() {
        AtomicLong holder = new AtomicLong();

        List<String> repeated = MeterRegistrations.repeated(() -> {
            Gauge.builder("canarealm.test.repeated", holder, AtomicLong::doubleValue).register(registry);
            Gauge.builder("canarealm.test.repeated", holder, AtomicLong::doubleValue).register(registry);
        });

        assertThat(repeated).hasSize(1);
    }
}
