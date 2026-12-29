// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FirstRealmChecks implements RealmChecks {

    private static final Logger log = LoggerFactory.getLogger(RealmChecks.class);

    private final RealmWatch primary;
    private final AtomicBoolean running = new AtomicBoolean();

    public FirstRealmChecks(RealmWatch primary) {
        this.primary = primary;
    }

    @Override
    public boolean runRound() {
        if (!running.compareAndSet(false, true)) {
            log.info("Check of realm '{}' skipped: the previous check is still running", primary.name());
            return false;
        }
        try {
            try {
                primary.runner().run();
            } catch (RuntimeException e) {
                log.error("Check of realm '{}' failed unexpectedly ({})", primary.name(), e.getClass().getName());
            }
            return true;
        } finally {
            running.set(false);
        }
    }

    @Override
    public boolean checkNow(String realm) {
        return primary.name().equals(realm) && primary.runner().checkNow();
    }

    @Override
    public <T> Optional<CheckRunner.AfterWrite<T>> afterWrite(String realm, Supplier<T> writes) {
        return primary.name().equals(realm) ? primary.runner().afterWrite(writes) : Optional.empty();
    }
}
