// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import java.time.Instant;
import java.util.List;

public record EventWindow(Instant from, Instant to, List<AdminEvent> events, int read, boolean truncated) {

    public EventWindow {
        events = List.copyOf(events);
    }

    public List<AdminEvent> since(Instant start) {
        return events.stream().filter(event -> !event.time().isBefore(start)).toList();
    }
}
