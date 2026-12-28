// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class JdbcAppStateTest {

    private static final Instant T0 = Instant.parse("2027-01-20T12:00:00Z");

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcAppState state = database.appState();

    @AfterEach
    void close() {
        database.close();
    }

    @Test
    void writesAndReadsARow() {
        state.write("a.text", "hello", null, T0);
        state.write("a.text", "again", T0.plusSeconds(5), T0.plusSeconds(10));

        JdbcAppState.AppStateRow row = state.read("a.text").orElseThrow();
        assertThat(row.text()).isEqualTo("again");
        assertThat(row.time()).isEqualTo(T0.plusSeconds(5));
        assertThat(row.updatedAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(state.read("missing")).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> state.write("empty", null, null, T0));
    }

    @Test
    void raiseTimeOnlyMovesForward() {
        assertThat(state.raiseTime("a.time", T0, T0)).isTrue();
        assertThat(state.raiseTime("a.time", T0.minusSeconds(60), T0)).isFalse();
        assertThat(state.raiseTime("a.time", T0, T0)).isFalse();
        assertThat(state.raiseTime("a.time", T0.plusSeconds(1), T0)).isTrue();

        assertThat(state.read("a.time").orElseThrow().time()).isEqualTo(T0.plusSeconds(1));
    }

    @Test
    void setTimeMayMoveBackAndDeleteRemovesTheRow() {
        state.raiseTime("a.time", T0, T0);
        state.setTime("a.time", T0.minusSeconds(3600), T0);

        assertThat(state.read("a.time").orElseThrow().time()).isEqualTo(T0.minusSeconds(3600));
        state.delete("a.time");
        assertThat(state.read("a.time")).isEmpty();
    }
}
