// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import com.canarealm.core.snapshot.RealmDocument;
import com.canarealm.core.snapshot.ResourceIndex;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class WhoLine {

    public static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'")
            .withZone(ZoneOffset.UTC);

    private static final Map<String, String> VERBS = Map.of("CREATE", "added", "DELETE", "removed", "UPDATE", "changed",
            "ACTION", "triggered");

    private static final Map<String, String> NAMED = Map.of(
            "clients", "client",
            "client-scopes", "client scope",
            "default-default-client-scopes", "realm default client scope",
            "default-optional-client-scopes", "realm optional client scope",
            "default-client-scopes", "default client scope",
            "optional-client-scopes", "optional client scope",
            "models", "protocol mapper",
            "roles-by-id", "role",
            "components", "component");

    private WhoLine() {
    }

    public static Optional<String> clientName(AdminEvent event, ResourceIndex index) {
        if (event.authRealmId() == null || !index.realmId().map(event.authRealmId()::equals).orElse(false)) {
            return Optional.empty();
        }
        return index.name(event.authClientId(), RealmDocument.CLIENTS);
    }

    public static List<String> lines(AdminEvent event, ResourceIndex index) {
        return List.of(describe(event, index), details(event, index));
    }

    public static String describe(AdminEvent event, ResourceIndex index) {
        String verb = VERBS.getOrDefault(event.operationType(), event.operationType().toLowerCase(Locale.ROOT));
        return "Who: " + verb + " at " + TIME.format(event.time()) + " by "
                + actor(event, clientName(event, index).orElse(null), index.realmId().orElse(null));
    }

    public static String details(AdminEvent event, ResourceIndex index) {
        return "  Admin event: " + eventText(event, index);
    }

    public static String eventText(AdminEvent event, ResourceIndex index) {
        String type = event.resourceType() == null ? "" : " " + event.resourceType();
        return event.operationType() + type + " on " + readablePath(event.resourcePath(), index);
    }

    public static String shortActor(AdminEvent event, ResourceIndex index) {
        String clientName = clientName(event, index).orElse(null);
        if (clientName != null) {
            return "client '" + clientName + "' of this realm";
        }
        if (event.authClientId() == null) {
            return "an unknown caller";
        }
        if (event.authRealmId() != null && event.authRealmId().equals(index.realmId().orElse(null))) {
            return "a client of this realm";
        }
        return "an administrator of another realm";
    }

    static String readablePath(String resourcePath, ResourceIndex index) {
        if (resourcePath == null) {
            return "the realm settings";
        }
        String[] segments = resourcePath.split("/");
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            String label = NAMED.get(segment);
            if (label != null && i + 1 < segments.length) {
                String id = segments[++i];
                parts.add(label + " '" + index.path(id).map(List::getLast).orElse(id) + "'");
            } else if (segment.equals("roles") && i + 1 < segments.length) {
                parts.add("role " + segments[++i]);
            } else if (segment.equals("instances") && i + 1 < segments.length) {
                parts.add("'" + segments[++i] + "'");
            } else if (segment.equals("scope-mappings") && i + 1 < segments.length && segments[i + 1].equals("realm")) {
                parts.add("realm scope mapping");
                i++;
            } else if (segment.equals("scope-mappings") && i + 2 < segments.length && segments[i + 1].equals("clients")) {
                String id = segments[i + 2];
                parts.add("scope mapping for client '" + index.name(id, RealmDocument.CLIENTS).orElse(id) + "'");
                i += 2;
            } else if (!segment.equals("protocol-mappers")) {
                parts.add(index.path(segment).map(path -> "'" + path.getLast() + "'").orElse(segment));
            }
        }
        return String.join(" > ", parts);
    }

    private static String actor(AdminEvent event, String clientName, String realmId) {
        if (clientName != null) {
            return "client '" + clientName + "' of this realm";
        }
        if (event.authClientId() == null) {
            return "an unknown caller";
        }
        if (event.authRealmId() != null && event.authRealmId().equals(realmId)) {
            return "client " + event.authClientId() + " of this realm";
        }
        return "an administrator of another realm (usually the master realm), through client id " + event.authClientId()
                + " (realm id " + (event.authRealmId() == null ? "unknown" : event.authRealmId()) + ")";
    }
}
