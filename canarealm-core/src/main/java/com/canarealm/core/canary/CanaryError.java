// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import java.util.Locale;

public enum CanaryError {

    UNREACHABLE,
    SERVER_ERROR,
    LOGIN_REFUSED,
    BAD_RESPONSE,
    KEYS,
    SIGNATURE,
    ISSUER,
    CLOCK;

    public String code() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static CanaryError fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT).replace('-', '_'));
    }
}
