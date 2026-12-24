// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatSummaryTest {

    @Test
    void survivesTheTripThroughTheOutboxColumn() {
        ChatSummary summary = new ChatSummary("DANGER", "shop", "title", "What failed", List.of("a", "b"), "why", "cause",
                "who", "fix", null, "token-canary", 7, Instant.parse("2026-12-21T08:16:20Z"));

        ChatSummary copy = ChatSummary.fromJson(summary.toJson());

        assertThat(copy).isEqualTo(summary);
        assertThat(copy.note()).isNull();
    }

    @Test
    void keepsAtMostFiveShortLinesSaysHowManyWereLeftOutAndDropsBlankFields() {
        ChatSummary summary = new ChatSummary("WARNING", "shop", "t\nwith a line break", "What changed",
                List.of("1", "2", "3", "4", "5", "6", "x".repeat(400)), " ", "", null, "fix", "note", "rule", 0, null);

        assertThat(summary.details()).containsExactly("1", "2", "3", "4", "and 3 more");
        assertThat(ChatSummary.fromJson(summary.toJson()).details()).isEqualTo(summary.details());
        assertThat(new ChatSummary("WARNING", "shop", "t", "What changed", List.of("1", "2", "3", "4", "5"), null, null,
                null, null, null, "rule", 0, null).details()).containsExactly("1", "2", "3", "4", "5");
        assertThat(summary.title()).isEqualTo("t with a line break");
        assertThat(summary.why()).isNull();
        assertThat(summary.cause()).isNull();
        assertThat(ChatSummary.fromJson(summary.toJson()).time()).isNull();
    }

    @Test
    void shortensAtASentenceEndWhenItCan() {
        String text = "First sentence is here. Second sentence is a lot longer and goes on and on. Third.";

        assertThat(ChatSummary.shorten(text, 40)).isEqualTo("First sentence is here.");
        assertThat(ChatSummary.shorten(text, 500)).isEqualTo(text);
        assertThat(ChatSummary.shorten("no sentence end at all in this text", 20)).isEqualTo("no sentence end a...");
    }

    @Test
    void theProblemIdIsFilledInWhenTheProblemIsStored() {
        Alert alert = new Alert(NotificationKind.OPENED, "s", "problem " + Alert.PROBLEM_ID, new ChatSummary("DANGER", "shop",
                "t", "What changed", List.of(), null, null, null, null, null, "rule", 0, null));

        Alert stored = alert.forProblem(42);

        assertThat(stored.body()).isEqualTo("problem 42");
        assertThat(stored.chat().problemId()).isEqualTo(42);
        assertThat(new Alert(NotificationKind.OPENED, "s", "b").forProblem(1).chat()).isNull();
    }
}
