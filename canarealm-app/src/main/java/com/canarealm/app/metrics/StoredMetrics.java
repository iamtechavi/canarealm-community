// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import com.canarealm.app.storage.JdbcMetricsQueries;
import com.canarealm.app.storage.JdbcMetricsQueries.ChannelCounts;
import com.canarealm.app.storage.JdbcMetricsQueries.RealmRef;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class StoredMetrics implements MeterBinder, ScrapeRefresh {

    private final JdbcMetricsQueries queries;
    private final URI serverUrl;
    private final Set<String> channels;
    private final Map<String, AtomicLong> values = new ConcurrentHashMap<>();
    private final Map<Long, long[]> snapshotSizes = new ConcurrentHashMap<>();
    private volatile MeterRegistry registry;

    public StoredMetrics(JdbcMetricsQueries queries, URI serverUrl, Set<String> channels) {
        this.queries = queries;
        this.serverUrl = serverUrl;
        this.channels = Set.copyOf(channels);
    }

    @Override
    public void bindTo(MeterRegistry meters) {
        registry = meters;
        for (String channel : new TreeSet<>(channels)) {
            channel(meters, new ChannelCounts(channel, 0, 0, 0));
        }
    }

    @Override
    public void refresh() {
        MeterRegistry meters = registry;
        if (meters == null) {
            return;
        }
        List<RealmRef> realms = queries.realms(serverUrl);
        Map<Long, long[]> open = queries.openCounts(serverUrl);
        for (RealmRef realm : realms) {
            Instant last = queries.lastSuccessfulCheck(realm.id()).orElse(null);
            if (last != null) {
                gauge(meters, "canarealm.check.last.success.timestamp", "seconds",
                        "When the last successful check of a realm finished, as a Unix time", last.toEpochMilli() / 1000.0,
                        "realm", realm.name());
            }
            counter(meters, "canarealm.changes", "Changes stored for a realm", queries.changeCount(realm.id()), "realm",
                    realm.name());
            long[] counts = open.getOrDefault(realm.id(), new long[2]);
            gauge(meters, "canarealm.problems.open", null, "Open problems of a realm by severity", counts[0],
                    "realm", realm.name(), "severity", "danger");
            gauge(meters, "canarealm.problems.open", null, "Open problems of a realm by severity", counts[1],
                    "realm", realm.name(), "severity", "warning");
            queries.latestSnapshotId(realm.id()).ifPresent(snapshot -> {
                long[] known = snapshotSizes.get(realm.id());
                if (known == null || known[0] != snapshot) {
                    known = new long[] {snapshot, queries.snapshotBytes(snapshot)};
                    snapshotSizes.put(realm.id(), known);
                }
                gauge(meters, "canarealm.snapshot.size", "bytes", "Size of the latest snapshot of a realm", known[1],
                        "realm", realm.name());
            });
        }
        Set<String> seen = new TreeSet<>(channels);
        for (ChannelCounts counts : queries.notificationCounts(serverUrl)) {
            seen.remove(counts.channel());
            channel(meters, counts);
        }
        for (String channel : seen) {
            channel(meters, new ChannelCounts(channel, 0, 0, 0));
        }
    }

    private void channel(MeterRegistry meters, ChannelCounts counts) {
        counter(meters, "canarealm.alerts.sent", "Alerts delivered on a channel", counts.sent(), "channel",
                counts.channel());
        counter(meters, "canarealm.alerts.failed", "Alerts given up on a channel", counts.failed(), "channel",
                counts.channel());
        gauge(meters, "canarealm.alerts.pending", null, "Alerts waiting in the outbox of a channel", counts.pending(),
                "channel", counts.channel());
    }

    private void counter(MeterRegistry meters, String name, String description, long count, String... tags) {
        holder(name, tags, count, holder -> FunctionCounter.builder(name, holder, AtomicLong::doubleValue)
                .description(description).tags(tags).register(meters));
    }

    private void gauge(MeterRegistry meters, String name, String unit, String description, double number,
            String... tags) {
        holder(name, tags, Double.doubleToLongBits(number), holder -> Gauge.builder(name, holder,
                held -> Double.longBitsToDouble(held.get())).baseUnit(unit).description(description).tags(tags)
                .register(meters));
    }

    private void holder(String name, String[] tags, long value, Consumer<AtomicLong> register) {
        values.computeIfAbsent(name + "|" + String.join("|", tags), key -> {
            AtomicLong created = new AtomicLong(value);
            register.accept(created);
            return created;
        }).set(value);
    }
}
