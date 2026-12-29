// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import java.time.Instant;
import java.util.List;

public record RealmState(String name, Access access, String detail, Instant lastCheck, String outcome,
        int failedInARow, List<String> notVisible) {

    public enum Access {
        NOT_CHECKED("not-checked"),
        READABLE("readable"),
        NO_ACCESS("cannot-read"),
        NOT_FOUND("not-found"),
        UNKNOWN("unknown");

        private final String code;

        Access(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public RealmState {
        notVisible = notVisible == null ? List.of() : List.copyOf(notVisible);
    }

    public static RealmState notChecked(String name) {
        return new RealmState(name, Access.NOT_CHECKED, null, null, null, 0, List.of());
    }

    public boolean cannotCheck() {
        return access == Access.NO_ACCESS || access == Access.NOT_FOUND || "failed".equals(outcome);
    }
}
