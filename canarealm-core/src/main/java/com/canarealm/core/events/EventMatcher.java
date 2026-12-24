// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import static com.canarealm.core.snapshot.CanonicalLayout.ANY;
import static com.canarealm.core.snapshot.RealmDocument.AUTHENTICATION_FLOWS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.COMPONENTS;
import static com.canarealm.core.snapshot.RealmDocument.COMPOSITES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_GROUPS;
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
import static com.canarealm.core.snapshot.RealmDocument.REQUIRED_ACTIONS;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import com.canarealm.core.describe.ChangeItem;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.snapshot.CanonicalLayout;
import com.canarealm.core.snapshot.CanonicalPath;
import com.canarealm.core.snapshot.ResourceIndex;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

public final class EventMatcher {

    public static final int MAX_EVENTS_PER_ITEM = 10;

    private static final String CREATE = "CREATE";
    private static final String DELETE = "DELETE";

    private static final List<List<String>> REALM_ROLE_USES = List.of(
            List.of(ANY, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES),
            List.of(ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES),
            List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES),
            List.of(GROUPS, ANY, "realmRoles"));

    private static final List<List<String>> CLIENT_SCOPE_USES = List.of(
            List.of(CLIENTS, ANY, DEFAULT_CLIENT_SCOPES),
            List.of(CLIENTS, ANY, OPTIONAL_CLIENT_SCOPES),
            List.of(REALM_DEFAULT_CLIENT_SCOPES, ANY));

    record Target(List<String> path, String element, List<List<String>> cascadeUses, String cascadeName) {

        Target(List<String> path) {
            this(path, null, List.of(), null);
        }

        Target withElement(String value) {
            return new Target(path, value, cascadeUses, cascadeName);
        }

        Target withCascade(List<List<String>> uses, String name) {
            return new Target(path, element, uses, name);
        }
    }

    public List<List<AdminEvent>> match(List<ChangeItem> items, List<AdminEvent> events, ResourceIndex index) {
        List<Target> targets = new ArrayList<>();
        for (AdminEvent event : events) {
            targets.add(target(event, index).orElse(null));
        }
        List<List<AdminEvent>> matched = new ArrayList<>();
        for (ChangeItem item : items) {
            List<AdminEvent> direct = new ArrayList<>();
            List<AdminEvent> cascaded = new ArrayList<>();
            for (int i = 0; i < events.size(); i++) {
                Target target = targets.get(i);
                AdminEvent event = events.get(i);
                if (target == null) {
                    continue;
                }
                if (matches(item, target, event.operationType())) {
                    direct.add(event);
                } else if (cascades(item, target, event.operationType())) {
                    cascaded.add(event);
                }
            }
            List<AdminEvent> chosen = direct.isEmpty() ? cascaded : direct;
            matched.add(List.copyOf(chosen.subList(Math.max(0, chosen.size() - MAX_EVENTS_PER_ITEM), chosen.size())));
        }
        return matched;
    }

    static Optional<Target> target(AdminEvent event, ResourceIndex index) {
        String resourcePath = event.resourcePath();
        if (resourcePath == null) {
            return "REALM".equals(event.resourceType()) ? Optional.of(new Target(List.of(REALM))) : Optional.empty();
        }
        List<String> segments = Arrays.asList(resourcePath.split("/"));
        String head = segments.getFirst();
        boolean delete = DELETE.equals(event.operationType());
        return switch (head) {
            case "events" -> Optional.of(new Target(List.of(REALM)));
            case "clients" -> owned(segments, index, CLIENTS).map(base -> clientTarget(base, rest(segments), index, delete));
            case "client-scopes" -> owned(segments, index, CLIENT_SCOPES)
                    .map(base -> scopeTarget(base, rest(segments), index, delete));
            case "default-default-client-scopes" -> realmDefault(segments, index, DEFAULT_SCOPES);
            case "default-optional-client-scopes" -> realmDefault(segments, index, OPTIONAL_SCOPES);
            case "roles" -> segments.size() < 2 ? Optional.of(new Target(List.of(ROLES))) : Optional.of(roleTarget(
                    List.of(ROLES, segments.get(1)), segments.subList(2, segments.size()), delete, REALM_ROLE_USES));
            case "roles-by-id" -> segments.size() < 2 ? Optional.empty()
                    : index.path(segments.get(1)).map(path -> withComposites(path, segments.subList(2, segments.size())));
            case "identity-provider" -> identityProviderTarget(segments, index);
            case "authentication" -> Optional.of(authenticationTarget(segments, index));
            case "components" -> Optional.of(segments.size() < 2 ? new Target(List.of(COMPONENTS))
                    : index.path(segments.get(1)).map(Target::new).orElse(new Target(List.of(COMPONENTS))));
            case "groups" -> Optional.of(new Target(List.of(GROUPS)));
            case "default-groups" -> Optional.of(new Target(List.of(DEFAULT_GROUPS)));
            default -> Optional.empty();
        };
    }

    private static Optional<List<String>> owned(List<String> segments, ResourceIndex index, String section) {
        if (segments.size() < 2) {
            return Optional.empty();
        }
        return index.path(segments.get(1)).filter(path -> path.size() == 2 && path.getFirst().equals(section));
    }

    private static List<String> rest(List<String> segments) {
        return segments.subList(2, segments.size());
    }

    private static Target clientTarget(List<String> base, List<String> rest, ResourceIndex index, boolean delete) {
        if (rest.isEmpty()) {
            return new Target(base);
        }
        String first = rest.getFirst();
        if ((first.equals("default-client-scopes") || first.equals("optional-client-scopes")) && rest.size() == 2) {
            String list = first.equals("default-client-scopes") ? DEFAULT_CLIENT_SCOPES : OPTIONAL_CLIENT_SCOPES;
            return new Target(append(base, list)).withElement(index.name(rest.get(1), CLIENT_SCOPES).orElse(null));
        }
        if (first.equals(ROLES) && rest.size() >= 2) {
            List<List<String>> uses = List.of(
                    List.of(ANY, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, base.get(1)),
                    List.of(ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, base.get(1)),
                    List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, base.get(1)),
                    List.of(GROUPS, ANY, CLIENT_ROLES, base.get(1)));
            return roleTarget(append(base, ROLES, rest.get(1)), rest.subList(2, rest.size()), delete, uses);
        }
        return ownerTarget(base, rest, index);
    }

    private static Target scopeTarget(List<String> base, List<String> rest, ResourceIndex index, boolean delete) {
        if (rest.isEmpty()) {
            Target target = new Target(base);
            return delete ? target.withCascade(CLIENT_SCOPE_USES, base.get(1)) : target;
        }
        return ownerTarget(base, rest, index);
    }

    private static Target ownerTarget(List<String> base, List<String> rest, ResourceIndex index) {
        String first = rest.getFirst();
        if (first.equals("protocol-mappers")) {
            if (rest.size() == 3 && rest.get(1).equals("models")) {
                Optional<List<String>> mapper = index.path(rest.get(2))
                        .filter(path -> CanonicalPath.startsWith(path, append(base, PROTOCOL_MAPPERS)));
                if (mapper.isPresent()) {
                    return new Target(mapper.get());
                }
            }
            return new Target(append(base, PROTOCOL_MAPPERS));
        }
        if (first.equals("scope-mappings")) {
            if (rest.size() == 2 && rest.get(1).equals(MAPPED_REALM_ROLES)) {
                return new Target(append(base, SCOPE_MAPPINGS, MAPPED_REALM_ROLES));
            }
            if (rest.size() == 3 && rest.get(1).equals(CLIENTS)) {
                return index.name(rest.get(2), CLIENTS)
                        .map(client -> new Target(append(base, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, client)))
                        .orElse(new Target(append(base, SCOPE_MAPPINGS)));
            }
            return new Target(append(base, SCOPE_MAPPINGS));
        }
        return new Target(base);
    }

    private static Target roleTarget(List<String> role, List<String> rest, boolean delete, List<List<String>> uses) {
        Target target = withComposites(role, rest);
        return delete && rest.isEmpty() ? target.withCascade(uses, role.getLast()) : target;
    }

    private static Target withComposites(List<String> path, List<String> rest) {
        return new Target(!rest.isEmpty() && rest.getFirst().equals(COMPOSITES) ? append(path, COMPOSITES) : path);
    }

    private static Optional<Target> realmDefault(List<String> segments, ResourceIndex index, String list) {
        Target target = new Target(List.of(REALM_DEFAULT_CLIENT_SCOPES, list));
        if (segments.size() != 2) {
            return Optional.of(target);
        }
        return Optional.of(target.withElement(index.name(segments.get(1), CLIENT_SCOPES).orElse(null)));
    }

    private static Optional<Target> identityProviderTarget(List<String> segments, ResourceIndex index) {
        if (segments.size() < 3 || !segments.get(1).equals("instances")) {
            return Optional.of(new Target(List.of(IDENTITY_PROVIDERS)));
        }
        List<String> provider = List.of(IDENTITY_PROVIDERS, segments.get(2));
        if (segments.size() >= 4 && segments.get(3).equals(MAPPERS)) {
            if (segments.size() >= 5) {
                Optional<List<String>> mapper = index.path(segments.get(4))
                        .filter(path -> CanonicalPath.startsWith(path, provider));
                if (mapper.isPresent()) {
                    return Optional.of(new Target(mapper.get()));
                }
            }
            return Optional.of(new Target(append(provider, MAPPERS)));
        }
        return Optional.of(new Target(provider));
    }

    private static Target authenticationTarget(List<String> segments, ResourceIndex index) {
        Target all = new Target(List.of(AUTHENTICATION_FLOWS));
        if (segments.size() < 3) {
            return all;
        }
        String kind = segments.get(1);
        String id = segments.get(2);
        return switch (kind) {
            case "flows" -> index.path(id).filter(path -> path.getFirst().equals(AUTHENTICATION_FLOWS)).map(Target::new)
                    .orElse(new Target(List.of(AUTHENTICATION_FLOWS, id)));
            case "executions", "config" -> index.path(id).map(Target::new).orElse(all);
            case "required-actions" -> new Target(List.of(REQUIRED_ACTIONS, id));
            default -> all;
        };
    }

    private static boolean matches(ChangeItem item, Target target, String operation) {
        if (!compatible(operation, item.kind())) {
            return false;
        }
        List<String> itemPath = item.path();
        List<String> targetPath = target.path();
        if (target.element() != null) {
            if (itemPath.equals(targetPath)) {
                return !item.isElementItem() || item.elements().contains(target.element());
            }
            return CanonicalPath.startsWith(targetPath, itemPath);
        }
        return CanonicalPath.startsWith(itemPath, targetPath) || CanonicalPath.startsWith(targetPath, itemPath);
    }

    private static boolean cascades(ChangeItem item, Target target, String operation) {
        if (target.cascadeName() == null || !DELETE.equals(operation) || item.kind() != DifferenceKind.REMOVED
                || !item.isElementItem() || !item.elements().contains(target.cascadeName())) {
            return false;
        }
        for (List<String> use : target.cascadeUses()) {
            if (CanonicalLayout.matches(use, item.path())) {
                return true;
            }
        }
        return false;
    }

    private static boolean compatible(String operation, DifferenceKind kind) {
        if (CREATE.equals(operation)) {
            return kind != DifferenceKind.REMOVED;
        }
        if (DELETE.equals(operation)) {
            return kind != DifferenceKind.ADDED;
        }
        return true;
    }

    private static List<String> append(List<String> path, String... segments) {
        List<String> longer = new ArrayList<>(path);
        longer.addAll(Arrays.asList(segments));
        return List.copyOf(longer);
    }
}
