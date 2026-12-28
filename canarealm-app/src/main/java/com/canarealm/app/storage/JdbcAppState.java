// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

public class JdbcAppState {

    public record AppStateRow(String name, String text, Instant time, Instant updatedAt) {
    }

    private final JdbcClient jdbc;

    public JdbcAppState(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppStateRow> read(String name) {
        return jdbc.sql("SELECT name, text_value, time_value, updated_at FROM app_state WHERE name = :name")
                .param("name", name)
                .query((rs, row) -> new AppStateRow(rs.getString("name"), rs.getString("text_value"),
                        Timestamps.instant(rs, "time_value"), Timestamps.instant(rs, "updated_at")))
                .optional();
    }

    public void write(String name, String text, Instant time, Instant at) {
        if (text == null && time == null) {
            throw new IllegalArgumentException("a state row needs a text or a time");
        }
        insertIgnore(name, text, time, at);
        jdbc.sql("UPDATE app_state SET text_value = :text, time_value = :time, updated_at = :at WHERE name = :name")
                .param("text", text)
                .param("time", Timestamps.of(time))
                .param("at", Timestamps.of(at))
                .param("name", name)
                .update();
    }

    public boolean raiseTime(String name, Instant value, Instant at) {
        Objects.requireNonNull(value, "value");
        if (insertIgnore(name, null, value, at)) {
            return true;
        }
        return jdbc.sql("""
                        UPDATE app_state SET time_value = :value, updated_at = :at
                        WHERE name = :name AND (time_value IS NULL OR time_value < :value)""")
                .param("value", Timestamps.of(value))
                .param("at", Timestamps.of(at))
                .param("name", name)
                .update() > 0;
    }

    public void setTime(String name, Instant value, Instant at) {
        write(name, null, value, at);
    }

    public void delete(String name) {
        jdbc.sql("DELETE FROM app_state WHERE name = :name").param("name", name).update();
    }

    private boolean insertIgnore(String name, String text, Instant time, Instant at) {
        return jdbc.sql("""
                        INSERT INTO app_state (name, text_value, time_value, updated_at)
                        VALUES (:name, :text, :time, :at) ON CONFLICT DO NOTHING""")
                .param("name", name)
                .param("text", text)
                .param("time", Timestamps.of(time))
                .param("at", Timestamps.of(at))
                .update() > 0;
    }
}
