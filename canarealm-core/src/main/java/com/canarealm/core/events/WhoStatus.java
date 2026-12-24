// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import java.util.Locale;

public enum WhoStatus {

    FOUND("found"),
    NOT_FOUND("no matching admin event was found (the change was made outside the admin API, or its events"
            + " expired; see the realm attribute adminEventsExpiration)"),
    EVENTS_OFF("admin events are off in this realm"),
    EVENTS_WERE_OFF("admin events were off in this realm when the change was made"),
    NOT_READABLE("Canarealm cannot read admin events (the reader needs the realm-management role view-events)"),
    FAILED("the admin events could not be read"),
    NOT_APPLICABLE("not looked up for this kind of change");

    private final String reason;

    WhoStatus(String reason) {
        this.reason = reason;
    }

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String unknownText() {
        return this == NOT_APPLICABLE ? "Who: " + reason : "Who: unknown, " + reason;
    }
}
