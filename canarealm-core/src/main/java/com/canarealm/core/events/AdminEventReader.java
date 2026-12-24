// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

public final class AdminEventReader {

    public static final int PAGE_SIZE = 100;

    public static final int MAX_EVENTS = 1000;

    private final KeycloakAdminApi api;

    public AdminEventReader(KeycloakAdminApi api) {
        this.api = api;
    }

    public EventWindow read(Instant from, Instant to) {
        Map<String, AdminEvent> events = new LinkedHashMap<>();
        int read = 0;
        boolean truncated = false;
        for (int first = 0; ; first += PAGE_SIZE) {
            if (first >= MAX_EVENTS) {
                truncated = hasMore(from, to, first);
                break;
            }
            JsonNode page = page(from, to, first, PAGE_SIZE);
            for (JsonNode raw : page) {
                read++;
                AdminEvent.of(raw).filter(event -> !event.aboutUsers())
                        .ifPresent(event -> events.putIfAbsent(event.id(), event));
            }
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        List<AdminEvent> ordered = new ArrayList<>(events.values());
        ordered.sort(Comparator.comparing(AdminEvent::time).thenComparing(AdminEvent::id));
        return new EventWindow(from, to, ordered, read, truncated);
    }

    private boolean hasMore(Instant from, Instant to, int first) {
        return !page(from, to, first, 1).isEmpty();
    }

    private JsonNode page(Instant from, Instant to, int first, int max) {
        AdminRequest request = AdminRequest.of("admin-events")
                .with("dateFrom", from.toEpochMilli())
                .with("dateTo", to.toEpochMilli())
                .with("direction", "desc")
                .with("first", first)
                .with("max", max);
        JsonNode page = api.get(request);
        if (!page.isArray()) {
            throw new KeycloakApiException(request + " did not return a JSON array");
        }
        return page;
    }
}
