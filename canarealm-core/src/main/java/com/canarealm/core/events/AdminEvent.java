// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public record AdminEvent(String id, Instant time, String operationType, String resourceType, String resourcePath,
        String authRealmId, String authClientId, String authUserId, String authIpAddress) {

    private static final Set<String> USER_RESOURCE_TYPES = Set.of("USER", "USER_LOGIN_FAILURE", "USER_SESSION",
            "GROUP_MEMBERSHIP", "ORGANIZATION_MEMBERSHIP");

    private static final Set<String> USER_PATH_SEGMENTS = Set.of("users", "members");

    public static Optional<AdminEvent> of(JsonNode raw) {
        String id = text(raw.path("id"));
        String operationType = text(raw.path("operationType"));
        JsonNode time = raw.path("time");
        if (id == null || operationType == null || !time.isNumber()) {
            return Optional.empty();
        }
        JsonNode auth = raw.path("authDetails");
        return Optional.of(new AdminEvent(id, Instant.ofEpochMilli(time.asLong()), operationType,
                text(raw.path("resourceType")), text(raw.path("resourcePath")), text(auth.path("realmId")),
                text(auth.path("clientId")), text(auth.path("userId")), text(auth.path("ipAddress"))));
    }

    public boolean aboutUsers() {
        if (resourceType != null && USER_RESOURCE_TYPES.contains(resourceType)) {
            return true;
        }
        if (resourcePath == null) {
            return false;
        }
        List<String> segments = Arrays.asList(resourcePath.split("/"));
        return segments.stream().anyMatch(USER_PATH_SEGMENTS::contains);
    }

    private static String text(JsonNode node) {
        return node.isString() && !node.stringValue().isBlank() ? node.stringValue() : null;
    }
}
