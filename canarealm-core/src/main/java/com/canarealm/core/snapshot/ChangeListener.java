// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

@FunctionalInterface
public interface ChangeListener {

    ChangeListener NONE = change -> null;

    String changeStored(StoredChange change);

    default String pending(long realmId) {
        return null;
    }
}
