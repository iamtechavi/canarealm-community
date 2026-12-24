// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import java.util.Locale;

public enum EventReadStatus {

    READ,
    OFF,
    DENIED,
    FAILED,
    SKIPPED;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
