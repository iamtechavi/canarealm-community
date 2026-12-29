// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import java.util.Optional;
import java.util.function.Supplier;

public interface RealmChecks extends Runnable {

    boolean runRound();

    @Override
    default void run() {
        runRound();
    }

    boolean checkNow(String realm);

    <T> Optional<CheckRunner.AfterWrite<T>> afterWrite(String realm, Supplier<T> writes);
}
