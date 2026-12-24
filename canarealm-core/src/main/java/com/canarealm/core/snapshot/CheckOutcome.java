// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.util.Locale;

public enum CheckOutcome {

    UNCHANGED,
    CHANGED,
    FAILED;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
