// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import java.util.Locale;

public enum NotificationKind {

    OPENED,
    RESOLVED;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static NotificationKind fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
