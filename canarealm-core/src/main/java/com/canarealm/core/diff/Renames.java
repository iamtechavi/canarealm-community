// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import static com.canarealm.core.snapshot.CanonicalLayout.ANY;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.COMPOSITES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.IDENTITY_PROVIDERS;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_REALM_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.PROTOCOL_MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import com.canarealm.core.snapshot.CanonicalLayout;
import com.canarealm.core.snapshot.CanonicalPath;
import com.canarealm.core.snapshot.ResourceIndex;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

public final class Renames {

    private static final Renames NONE = new Renames(Map.of());

    private static final List<List<String>> RENAMEABLE = List.of(
            List.of(CLIENTS, ANY),
            List.of(CLIENT_SCOPES, ANY),
            List.of(ROLES, ANY),
            List.of(CLIENTS, ANY, ROLES, ANY),
            List.of(CLIENTS, ANY, PROTOCOL_MAPPERS, ANY),
            List.of(CLIENT_SCOPES, ANY, PROTOCOL_MAPPERS, ANY),
            List.of(IDENTITY_PROVIDERS, ANY),
            List.of(IDENTITY_PROVIDERS, ANY, MAPPERS, ANY));

    private static final List<List<String>> SCOPE_LISTS = List.of(
            List.of(CLIENTS, ANY, DEFAULT_CLIENT_SCOPES),
            List.of(CLIENTS, ANY, OPTIONAL_CLIENT_SCOPES),
            List.of(REALM_DEFAULT_CLIENT_SCOPES, DEFAULT_SCOPES),
            List.of(REALM_DEFAULT_CLIENT_SCOPES, OPTIONAL_SCOPES));

    private static final List<List<String>> REALM_ROLE_LISTS = List.of(
            List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES),
            List.of(CLIENTS, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES),
            List.of(ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES),
            List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES),
            List.of(GROUPS, ANY, "realmRoles"));

    private static final List<List<String>> CLIENT_KEYED = List.of(
            List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES),
            List.of(CLIENTS, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES),
            List.of(ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES),
            List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES),
            List.of(GROUPS, ANY, CLIENT_ROLES));

    private final Map<List<String>, List<String>> paths;

    private Renames(Map<List<String>, List<String>> paths) {
        this.paths = paths;
    }

    public static Renames none() {
        return NONE;
    }

    public static Renames of(Map<List<String>, List<String>> paths) {
        List<Map.Entry<List<String>, List<String>>> sorted = new ArrayList<>(paths.entrySet());
        sorted.sort(Comparator.comparingInt(entry -> entry.getKey().size()));
        Map<List<String>, List<String>> kept = new LinkedHashMap<>();
        for (Map.Entry<List<String>, List<String>> entry : sorted) {
            Renames shorter = new Renames(kept);
            if (!shorter.apply(entry.getKey()).equals(entry.getValue())) {
                kept.put(List.copyOf(entry.getKey()), List.copyOf(entry.getValue()));
            }
        }
        return kept.isEmpty() ? NONE : new Renames(Map.copyOf(kept));
    }

    public static Renames detect(ResourceIndex previousIndex, ResourceIndex currentIndex, JsonNode previous,
            JsonNode current) {
        Map<List<String>, List<String>> candidates = new LinkedHashMap<>();
        currentIndex.paths().forEach((id, after) -> previousIndex.path(id).ifPresent(before -> {
            if (!before.equals(after) && isRenameable(before) && isRenameable(after) && before.size() == after.size()
                    && before.getFirst().equals(after.getFirst()) && movedAway(before, after, previous, current)) {
                candidates.put(before, after);
            }
        }));
        Renames byId = of(candidates);
        Map<List<String>, List<String>> all = new LinkedHashMap<>(candidates);
        all.putAll(recreatedMappers(byId, previous, current));
        return of(all);
    }

    private static boolean movedAway(List<String> before, List<String> after, JsonNode previous, JsonNode current) {
        return CanonicalPath.at(previous, before).isObject() && !CanonicalPath.at(current, before).isObject()
                && CanonicalPath.at(current, after).isObject() && !CanonicalPath.at(previous, after).isObject();
    }

    private static Map<List<String>, List<String>> recreatedMappers(Renames known, JsonNode previous, JsonNode current) {
        Map<List<String>, List<String>> found = new LinkedHashMap<>();
        Set<List<String>> taken = new HashSet<>(known.paths.values());
        for (String section : List.of(CLIENTS, CLIENT_SCOPES)) {
            for (Map.Entry<String, JsonNode> owner : previous.path(section).properties()) {
                List<String> ownerBefore = List.of(section, owner.getKey());
                List<String> ownerAfter = known.apply(ownerBefore);
                JsonNode mappersAfter = CanonicalPath.at(current, ownerAfter).path(PROTOCOL_MAPPERS);
                for (Map.Entry<String, JsonNode> mapper : owner.getValue().path(PROTOCOL_MAPPERS).properties()) {
                    List<String> before = List.of(section, owner.getKey(), PROTOCOL_MAPPERS, mapper.getKey());
                    if (known.paths.containsKey(before) || mappersAfter.has(mapper.getKey())) {
                        continue;
                    }
                    for (Map.Entry<String, JsonNode> candidate : mappersAfter.properties()) {
                        List<String> after = List.of(section, ownerAfter.get(1), PROTOCOL_MAPPERS, candidate.getKey());
                        boolean isNew = !owner.getValue().path(PROTOCOL_MAPPERS).has(candidate.getKey());
                        if (isNew && !taken.contains(after) && KeycloakDefaults.sameMapper(mapper.getValue(), candidate.getValue())) {
                            found.put(before, after);
                            taken.add(after);
                            break;
                        }
                    }
                }
            }
        }
        return found;
    }

    private static boolean isRenameable(List<String> path) {
        for (List<String> pattern : RENAMEABLE) {
            if (CanonicalLayout.matches(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return paths.isEmpty();
    }

    public Map<List<String>, List<String>> paths() {
        return paths;
    }

    public List<String> apply(List<String> path) {
        List<String> best = null;
        for (List<String> before : paths.keySet()) {
            if (CanonicalPath.startsWith(path, before) && (best == null || before.size() > best.size())) {
                best = before;
            }
        }
        if (best == null) {
            return path;
        }
        List<String> renamed = new ArrayList<>(paths.get(best));
        renamed.addAll(path.subList(best.size(), path.size()));
        return List.copyOf(renamed);
    }

    public String name(List<String> objectPath) {
        return apply(objectPath).getLast();
    }

    public JsonNode rewrite(JsonNode previous) {
        if (paths.isEmpty()) {
            return previous;
        }
        JsonNode document = previous.deepCopy();
        List<Map.Entry<List<String>, List<String>>> sorted = new ArrayList<>(paths.entrySet());
        sorted.sort(Comparator.comparingInt(entry -> entry.getKey().size()));
        for (Map.Entry<List<String>, List<String>> entry : sorted) {
            List<String> before = entry.getKey();
            List<String> after = entry.getValue();
            if (!(CanonicalPath.at(document, after.subList(0, after.size() - 1)) instanceof ObjectNode parent)) {
                continue;
            }
            JsonNode node = parent.remove(before.getLast());
            if (node == null) {
                continue;
            }
            parent.set(after.getLast(), node);
            references(document, before, after);
        }
        return document;
    }

    private static void references(JsonNode document, List<String> before, List<String> after) {
        String oldName = before.getLast();
        String newName = after.getLast();
        if (CanonicalLayout.matches(List.of(CLIENT_SCOPES, ANY), before)) {
            SCOPE_LISTS.forEach(pattern -> replaceElements(document, pattern, oldName, newName));
        } else if (CanonicalLayout.matches(List.of(ROLES, ANY), before)) {
            REALM_ROLE_LISTS.forEach(pattern -> replaceElements(document, pattern, oldName, newName));
            if (document.path(REALM).path("defaultRole") instanceof ObjectNode defaultRole
                    && defaultRole.path("name").asString("").equals(oldName)) {
                defaultRole.put("name", newName);
            }
        } else if (CanonicalLayout.matches(List.of(CLIENTS, ANY), before)) {
            CLIENT_KEYED.forEach(pattern -> renameKeys(document, pattern, oldName, newName));
        } else if (CanonicalLayout.matches(List.of(CLIENTS, ANY, ROLES, ANY), before)) {
            String client = after.get(1);
            for (List<String> pattern : CLIENT_KEYED) {
                List<String> lists = new ArrayList<>(pattern);
                lists.add(client);
                replaceElements(document, lists, oldName, newName);
            }
        }
    }

    private static void replaceElements(JsonNode document, List<String> pattern, String oldName, String newName) {
        for (JsonNode node : matching(document, pattern)) {
            if (node instanceof ArrayNode array) {
                for (int i = 0; i < array.size(); i++) {
                    if (array.get(i).isString() && array.get(i).stringValue().equals(oldName)) {
                        array.set(i, StringNode.valueOf(newName));
                    }
                }
            }
        }
    }

    private static void renameKeys(JsonNode document, List<String> pattern, String oldName, String newName) {
        for (JsonNode node : matching(document, pattern)) {
            if (node instanceof ObjectNode object && object.has(oldName) && !object.has(newName)) {
                object.set(newName, object.remove(oldName));
            }
        }
    }

    private static List<JsonNode> matching(JsonNode document, List<String> pattern) {
        List<JsonNode> nodes = new ArrayList<>(List.of(document));
        for (String segment : pattern) {
            List<JsonNode> next = new ArrayList<>();
            for (JsonNode node : nodes) {
                if (segment.equals(ANY)) {
                    node.forEach(next::add);
                } else if (node.has(segment)) {
                    next.add(node.get(segment));
                }
            }
            nodes = next;
        }
        return nodes;
    }

    @Override
    public String toString() {
        return "Renames" + paths;
    }
}
