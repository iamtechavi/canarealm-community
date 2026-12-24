// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import java.util.Locale;

public enum DifferenceCategory {

    REALM,
    PERMISSION,
    FORMAT;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
