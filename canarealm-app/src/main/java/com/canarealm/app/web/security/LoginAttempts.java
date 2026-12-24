// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import com.canarealm.core.snapshot.CanonicalJson;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public class LoginAttempts {

    static final int MAX_ENTRIES = 10_000;
    static final int ADDRESS_FACTOR = 4;
    static final int MAX_KEY_PART = 64;
    static final int PRUNE_EVERY = 256;
    static final Duration PRUNE_INTERVAL = Duration.ofMinutes(1);

    public enum Verdict {
        CHECK,
        LOCKED,
        BUSY
    }

    public record Admission(Verdict verdict, Duration delay, boolean throttleStarted) {

        static Admission check(Duration delay, boolean throttleStarted) {
            return new Admission(Verdict.CHECK, delay, throttleStarted);
        }

        static Admission locked(Duration remaining) {
            return new Admission(Verdict.LOCKED, remaining, false);
        }

        static Admission busy() {
            return new Admission(Verdict.BUSY, Duration.ZERO, false);
        }
    }

    private final int maxFailures;
    private final Duration lockout;
    private final Duration maxLockout;
    private final int nameBurst;
    private final Duration nameInterval;
    private final Duration maxNameWait;
    private final Clock clock;
    private final Map<String, Attempt> entries = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Attempt> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private int operations;
    private Instant lastPrune;

    public LoginAttempts(int maxFailures, Duration lockout, Duration maxLockout, Clock clock) {
        if (maxFailures < 1) {
            throw new InvalidUiConfigurationException("canarealm.ui.login.max-failures must be at least 1");
        }
        if (lockout == null || lockout.isNegative() || lockout.isZero()) {
            throw new InvalidUiConfigurationException("canarealm.ui.login.lockout must be positive");
        }
        if (maxLockout == null || maxLockout.compareTo(lockout) < 0) {
            throw new InvalidUiConfigurationException("canarealm.ui.login.max-lockout must not be shorter than"
                    + " canarealm.ui.login.lockout");
        }
        this.maxFailures = maxFailures;
        this.lockout = lockout;
        this.maxLockout = maxLockout;
        this.nameBurst = maxFailures * ADDRESS_FACTOR;
        this.nameInterval = lockout.dividedBy(maxFailures);
        this.maxNameWait = nameInterval.multipliedBy(2);
        this.clock = clock;
        this.lastPrune = clock.instant();
    }

    public Duration nameInterval() {
        return nameInterval;
    }

    public synchronized Admission begin(String username, String address) {
        Instant now = clock.instant();
        prune(now);
        Attempt user = entries.computeIfAbsent(userKey(username, address), ignored -> new Attempt());
        Attempt all = entries.computeIfAbsent(addressKey(address), ignored -> new Attempt());
        refresh(user, now);
        refresh(all, now);
        Duration locked = longer(remaining(user, now), remaining(all, now));
        if (!locked.isZero()) {
            return Admission.locked(locked);
        }
        if (user.failures + user.inFlight >= maxFailures || all.failures + all.inFlight >= maxFailures * ADDRESS_FACTOR) {
            return Admission.busy();
        }
        Attempt name = entries.computeIfAbsent(nameKey(username), ignored -> new Attempt());
        refill(name, now);
        double after = name.tokens - 1;
        Duration wait = after >= 0 ? Duration.ZERO
                : Duration.ofNanos((long) Math.ceil(-after * nameInterval.toNanos()));
        if (wait.compareTo(maxNameWait) > 0) {
            return Admission.busy();
        }
        name.tokens = after;
        boolean started = !wait.isZero() && !name.throttling;
        if (!wait.isZero()) {
            name.throttling = true;
        }
        user.inFlight++;
        all.inFlight++;
        return Admission.check(wait, started);
    }

    public synchronized Optional<Duration> lockedFor(String username, String address) {
        Instant now = clock.instant();
        Duration longest = Duration.ZERO;
        for (String key : new String[] {userKey(username, address), addressKey(address)}) {
            Attempt entry = entries.get(key);
            if (entry != null) {
                longest = longer(longest, remaining(entry, now));
            }
        }
        return longest.isZero() ? Optional.empty() : Optional.of(longest);
    }

    public synchronized Optional<Duration> failed(String username, String address) {
        Instant now = clock.instant();
        Duration user = count(userKey(username, address), maxFailures, now);
        Duration all = count(addressKey(address), maxFailures * ADDRESS_FACTOR, now);
        Duration longer = longer(user, all);
        return longer.isZero() ? Optional.empty() : Optional.of(longer);
    }

    public synchronized void succeeded(String username, String address) {
        Instant now = clock.instant();
        String key = userKey(username, address);
        Attempt user = entries.get(key);
        if (user != null) {
            user.inFlight = Math.max(0, user.inFlight - 1);
            if (user.inFlight == 0) {
                entries.remove(key);
            } else {
                user.failures = 0;
                user.locks = 0;
                user.lockedUntil = null;
            }
        }
        release(addressKey(address));
        refund(nameKey(username), now);
    }

    public synchronized void abandoned(String username, String address) {
        Instant now = clock.instant();
        release(userKey(username, address));
        release(addressKey(address));
        refund(nameKey(username), now);
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized int longestKey() {
        return entries.keySet().stream().mapToInt(String::length).max().orElse(0);
    }

    private Duration count(String key, int limit, Instant now) {
        Attempt entry = entries.computeIfAbsent(key, ignored -> new Attempt());
        entry.inFlight = Math.max(0, entry.inFlight - 1);
        refresh(entry, now);
        entry.lastFailure = now;
        entry.failures++;
        if (entry.failures < limit || entry.lockedUntil != null) {
            return Duration.ZERO;
        }
        Duration wait = lockout.multipliedBy(1L << Math.min(entry.locks, 20));
        if (wait.compareTo(maxLockout) > 0) {
            wait = maxLockout;
        }
        entry.locks++;
        entry.lockedUntil = now.plus(wait);
        return wait;
    }

    private void refresh(Attempt entry, Instant now) {
        if (entry.lastFailure != null && Duration.between(entry.lastFailure, now).compareTo(maxLockout.multipliedBy(2)) > 0) {
            entry.locks = 0;
            entry.failures = 0;
        }
        if (entry.lockedUntil != null && !now.isBefore(entry.lockedUntil)) {
            entry.lockedUntil = null;
            entry.failures = 0;
        }
    }

    private void refill(Attempt name, Instant now) {
        if (name.tokensAt == null) {
            name.tokens = nameBurst;
        } else {
            double earned = (double) Duration.between(name.tokensAt, now).toNanos() / nameInterval.toNanos();
            name.tokens = Math.min(nameBurst, name.tokens + Math.max(0, earned));
        }
        name.tokensAt = now;
        if (name.tokens >= nameBurst) {
            name.throttling = false;
        }
    }

    private void refund(String key, Instant now) {
        Attempt name = entries.get(key);
        if (name != null) {
            refill(name, now);
            name.tokens = Math.min(nameBurst, name.tokens + 1);
        }
    }

    private void release(String key) {
        Attempt entry = entries.get(key);
        if (entry != null) {
            entry.inFlight = Math.max(0, entry.inFlight - 1);
        }
    }

    private void prune(Instant now) {
        operations++;
        if (operations % PRUNE_EVERY != 0 && Duration.between(lastPrune, now).compareTo(PRUNE_INTERVAL) < 0) {
            return;
        }
        lastPrune = now;
        Duration quiet = maxLockout.multipliedBy(2);
        Iterator<Attempt> iterator = entries.values().iterator();
        while (iterator.hasNext()) {
            Attempt entry = iterator.next();
            boolean locked = entry.lockedUntil != null && now.isBefore(entry.lockedUntil);
            boolean recent = entry.lastFailure != null && Duration.between(entry.lastFailure, now).compareTo(quiet) <= 0;
            boolean draining = entry.tokensAt != null && entry.tokens
                    + (double) Duration.between(entry.tokensAt, now).toNanos() / nameInterval.toNanos() < nameBurst;
            if (!locked && !recent && !draining && entry.inFlight == 0) {
                iterator.remove();
            }
        }
    }

    private static Duration remaining(Attempt entry, Instant now) {
        return entry.lockedUntil != null && now.isBefore(entry.lockedUntil) ? Duration.between(now, entry.lockedUntil)
                : Duration.ZERO;
    }

    private static Duration longer(Duration first, Duration second) {
        return first.compareTo(second) >= 0 ? first : second;
    }

    private static String userKey(String username, String address) {
        return "user:" + part(username == null ? "" : username.strip().toLowerCase(Locale.ROOT)) + "|" + address(address);
    }

    private static String nameKey(String username) {
        return "name:" + part(username == null ? "" : username.strip().toLowerCase(Locale.ROOT));
    }

    private static String addressKey(String address) {
        return "address:" + address(address);
    }

    private static String address(String address) {
        return address == null || address.isBlank() ? "unknown" : part(address.strip());
    }

    private static String part(String value) {
        return value.length() <= MAX_KEY_PART ? value : "sha256:" + CanonicalJson.sha256Hex(value).substring(0, 32);
    }

    private static final class Attempt {
        private int failures;
        private int locks;
        private int inFlight;
        private Instant lockedUntil;
        private Instant lastFailure;
        private double tokens;
        private Instant tokensAt;
        private boolean throttling;
    }
}
