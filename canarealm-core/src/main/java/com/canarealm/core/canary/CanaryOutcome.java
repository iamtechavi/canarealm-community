// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import java.util.Locale;

public enum CanaryOutcome {

    PASSED,
    FAILED,
    ERROR;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static CanaryOutcome fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
