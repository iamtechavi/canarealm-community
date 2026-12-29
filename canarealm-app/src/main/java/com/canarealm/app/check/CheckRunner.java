// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.SnapshotRecorder;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CheckRunner implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(CheckRunner.class);

    private static final String ANALYSIS_FAILED = "analysis failed";

    public static final Duration RECHECK_WAIT = Duration.ofSeconds(60);

    private final SnapshotRecorder recorder;
    private final KeycloakTarget target;
    private final Supplier<List<AfterCheck>> afterChecks;

    public CheckRunner(SnapshotRecorder recorder, KeycloakTarget target) {
        this(recorder, target, List::of);
    }

    public CheckRunner(SnapshotRecorder recorder, KeycloakTarget target, Supplier<List<AfterCheck>> afterChecks) {
        this.recorder = recorder;
        this.target = target;
        this.afterChecks = afterChecks;
    }

    public String realm() {
        return target.realm();
    }

    @Override
    public void run() {
        Optional<CheckResult> result = check(recorder::check);
        result.ifPresent(this::afterCheck);
    }

    public boolean checkNow() {
        return check(() -> recorder.check(RECHECK_WAIT)).filter(result -> result.outcome() != CheckOutcome.FAILED)
                .isPresent();
    }

    public <T> Optional<AfterWrite<T>> afterWrite(Supplier<T> writes) {
        Optional<AfterWrite<T>> done = recorder.exclusive(RECHECK_WAIT,
                () -> new AfterWrite<>(writes.get(), check(recorder::check).orElse(null)));
        done.map(AfterWrite::check).ifPresent(this::afterCheck);
        return done;
    }

    public record AfterWrite<T>(T value, CheckResult check) {
    }

    private Optional<CheckResult> check(Supplier<Optional<CheckResult>> check) {
        try {
            Optional<CheckResult> result = check.get();
            if (result.isPresent()) {
                log(result.get());
            } else {
                log.info("Check of realm '{}' skipped: the previous check is still running", target.realm());
            }
            return result;
        } catch (RuntimeException e) {
            log.error("Check of realm '{}' failed unexpectedly ({})", target.realm(), e.getClass().getName());
            return Optional.empty();
        }
    }

    private void afterCheck(CheckResult result) {
        for (AfterCheck hook : afterChecks.get()) {
            try {
                hook.checked(target.realm(), result);
            } catch (RuntimeException e) {
                log.error("A step after check {} of realm '{}' failed unexpectedly ({})", result.checkRunId(),
                        target.realm(), e.getClass().getName());
            }
        }
    }

    private void log(CheckResult result) {
        String run = result.checkRunId() == null ? "-" : result.checkRunId().toString();
        long millis = result.duration().toMillis();
        String analysis = result.analysis() == null ? "" : ": " + result.analysis();
        boolean analysisFailed = analysis.contains(ANALYSIS_FAILED);
        switch (result.outcome()) {
            case UNCHANGED -> log(analysisFailed, "Check {} of realm '{}': unchanged, snapshot {} (hash {}), {} ms{}",
                    run, target.realm(), result.snapshotId(), shortHash(result.hash()), millis, analysis);
            case CHANGED -> {
                if (result.firstSnapshot()) {
                    log(analysisFailed, "Check {} of realm '{}': changed, first snapshot {} (hash {}), {} ms{}",
                            run, target.realm(), result.snapshotId(), shortHash(result.hash()), millis, analysis);
                } else {
                    log(analysisFailed,
                            "Check {} of realm '{}': changed, new snapshot {} (hash {}) after snapshot {}, change {}, {} ms{}",
                            run, target.realm(), result.snapshotId(), shortHash(result.hash()),
                            result.previousSnapshotId(), result.changeId(), millis, analysis);
                }
            }
            case FAILED -> log.warn("Check {} of realm '{}': failed, {} ({} ms){}",
                    run, target.realm(), result.errorMessage(), millis, analysis);
        }
    }

    private static void log(boolean warn, String format, Object... arguments) {
        if (warn) {
            log.warn(format, arguments);
        } else {
            log.info(format, arguments);
        }
    }

    private static String shortHash(String hash) {
        return hash == null ? "-" : hash.substring(0, Math.min(12, hash.length()));
    }
}
