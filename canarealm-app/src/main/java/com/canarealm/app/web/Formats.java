// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

public final class Formats {

    public static final int LIST_TEXT = 160;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
            .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC);

    private final Clock clock;

    public Formats(Clock clock) {
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    public Instant startOfToday() {
        return now().truncatedTo(ChronoUnit.DAYS);
    }

    public String time(Instant instant) {
        return instant == null ? "" : TIME.format(instant);
    }

    public String clock(Instant instant) {
        return instant == null ? "" : CLOCK.format(instant);
    }

    public String shortClock(Instant instant) {
        return instant == null ? "" : SHORT.format(instant);
    }

    public String iso(Instant instant) {
        return instant == null ? "" : ISO.format(instant);
    }

    public String ago(Instant instant) {
        if (instant == null) {
            return "";
        }
        Duration age = Duration.between(instant, now());
        if (age.isNegative()) {
            return "in " + span(age.negated());
        }
        if (age.toSeconds() < 10) {
            return "just now";
        }
        return span(age) + " ago";
    }

    public String span(Duration duration) {
        long seconds = Math.max(0, duration.toSeconds());
        if (seconds < 60) {
            return plural(seconds, "second");
        }
        if (seconds < 3600) {
            return plural(Math.round(seconds / 60.0), "minute");
        }
        if (seconds < 86400) {
            return plural(Math.round(seconds / 3600.0), "hour");
        }
        return plural(Math.round(seconds / 86400.0), "day");
    }

    public String every(Duration duration) {
        if (duration == null) {
            return "";
        }
        long seconds = duration.toSeconds();
        if (seconds % 3600 == 0) {
            return seconds == 3600 ? "every hour" : "every " + plural(seconds / 3600, "hour");
        }
        if (seconds % 60 == 0) {
            return seconds == 60 ? "every minute" : "every " + plural(seconds / 60, "minute");
        }
        return "every " + plural(seconds, "second");
    }

    public String exact(Duration duration) {
        if (duration == null) {
            return "";
        }
        long seconds = duration.toSeconds();
        if (seconds > 0 && seconds % 86400 == 0) {
            return plural(seconds / 86400, "day");
        }
        if (seconds > 0 && seconds % 3600 == 0) {
            return plural(seconds / 3600, "hour");
        }
        if (seconds > 0 && seconds % 60 == 0) {
            return plural(seconds / 60, "minute");
        }
        return plural(seconds, "second");
    }

    public String seconds(long seconds) {
        return exact(Duration.ofSeconds(seconds));
    }

    public String quoted(String text) {
        return "'" + (text == null ? "" : text) + "'";
    }

    public String millis(Instant start, Instant end) {
        if (start == null || end == null) {
            return "";
        }
        return Duration.between(start, end).toMillis() + " ms";
    }

    public String and(List<String> names) {
        if (names.size() <= 1) {
            return String.join("", names);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }

    public String plural(long count, String word) {
        return count + " " + word + (count == 1 ? "" : "s");
    }

    public String cut(String text) {
        return cut(text, LIST_TEXT);
    }

    public String cut(String text, int length) {
        if (text == null) {
            return "";
        }
        String single = text.replaceAll("\\s+", " ").strip();
        return single.length() <= length ? single : single.substring(0, length - 1).stripTrailing() + "…";
    }

    public String hash(String hash) {
        return hash == null ? "" : hash.substring(0, Math.min(12, hash.length()));
    }

    public String canaryOutcome(String outcome) {
        return CanaryTexts.outcome(outcome);
    }

    public String canaryStyle(String outcome) {
        return CanaryTexts.style(outcome);
    }

    public String canaryTrigger(String trigger) {
        return CanaryTexts.trigger(trigger);
    }

    public String canaryError(String kind) {
        return CanaryTexts.error(kind);
    }

    public String channel(String key) {
        return Channels.name(key);
    }

    public String firstLine(String text) {
        return text == null ? "" : text.lines().findFirst().orElse("").strip();
    }
}
