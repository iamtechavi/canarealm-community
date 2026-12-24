// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.describe;

import static com.canarealm.core.describe.Names.quoted;
import static com.canarealm.core.describe.Names.value;
import static com.canarealm.core.snapshot.CanonicalLayout.ANY;
import static com.canarealm.core.snapshot.CanonicalLayout.matches;
import static com.canarealm.core.snapshot.RealmDocument.ATTRIBUTES;
import static com.canarealm.core.snapshot.RealmDocument.AUTHENTICATION_FLOWS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.COMPONENTS;
import static com.canarealm.core.snapshot.RealmDocument.COMPOSITES;
import static com.canarealm.core.snapshot.RealmDocument.CONFIG;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.EXECUTIONS;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.IDENTITY_PROVIDERS;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_REALM_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.PROTOCOL_MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REQUIRED_ACTIONS;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import com.canarealm.core.diff.Diff;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceCategory;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.diff.KeycloakDefaults;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

public final class ChangeDescriber {

    public static final int GROUP_THRESHOLD = 5;

    private static final int LISTED_VALUES = 3;

    private static final String NO_EFFECT = " (no effect: Keycloak's default)";

    public List<ChangeItem> describe(Diff diff, JsonNode previous, JsonNode current) {
        Map<String, Integer> elementCounts = new HashMap<>();
        for (Difference difference : diff.differences()) {
            if (difference.element()) {
                elementCounts.merge(difference.kind() + " " + difference.pointer(), 1, Integer::sum);
            }
        }
        Map<String, List<Difference>> groups = new LinkedHashMap<>();
        int single = 0;
        for (Difference difference : diff.differences()) {
            List<String> mapper = mapperPath(difference.path());
            String key;
            if (mapper != null && difference.path().size() > mapper.size()) {
                key = "mapper " + CanonicalPath.pointer(mapper);
            } else if (isSingleValueSetting(difference, elementCounts)) {
                key = "value " + difference.pointer();
            } else if (difference.element()
                    && elementCounts.get(difference.kind() + " " + difference.pointer()) > GROUP_THRESHOLD) {
                key = "set " + difference.kind() + " " + difference.pointer();
            } else {
                key = "single " + single++;
            }
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(difference);
        }
        List<ChangeItem> items = new ArrayList<>();
        groups.forEach((key, differences) -> {
            if (key.startsWith("mapper ")) {
                items.add(mapperItem(differences, previous, current));
            } else if (key.startsWith("value ") && differences.size() == 2) {
                items.add(valueItem(differences, previous, current));
            } else if (key.startsWith("set ")) {
                items.add(setItem(differences, previous, current));
            } else {
                for (Difference difference : differences) {
                    items.add(new ChangeItem(difference.category(), difference.kind(), difference.path(),
                            difference.before(), difference.after(), sentence(difference, previous, current),
                            List.of(difference)));
                }
            }
        });
        return items;
    }

    private static boolean isSingleValueSetting(Difference difference, Map<String, Integer> elementCounts) {
        return difference.element() && matches(List.of(COMPONENTS, ANY, ANY, CONFIG, ANY), difference.path())
                && elementCounts.getOrDefault(DifferenceKind.ADDED + " " + difference.pointer(), 0) == 1
                && elementCounts.getOrDefault(DifferenceKind.REMOVED + " " + difference.pointer(), 0) == 1;
    }

    private ChangeItem valueItem(List<Difference> differences, JsonNode previous, JsonNode current) {
        Difference removed = differences.stream().filter(d -> d.kind() == DifferenceKind.REMOVED).findFirst()
                .orElse(differences.getFirst());
        Difference added = differences.stream().filter(d -> d.kind() == DifferenceKind.ADDED).findFirst()
                .orElse(differences.getLast());
        boolean hidden = Names.hidesValue(removed.path().getLast());
        String sentence = subject(removed.path(), previous, current) + " changed"
                + (hidden ? "" : " from " + value(removed.before()) + " to " + value(added.after()));
        return new ChangeItem(DifferenceCategory.REALM, DifferenceKind.CHANGED, removed.path(),
                CanonicalPath.at(previous, removed.path()), CanonicalPath.at(current, removed.path()), limit(sentence),
                differences);
    }

    public static List<String> mapperPath(List<String> path) {
        if (path.size() >= 4 && (path.get(0).equals(CLIENTS) || path.get(0).equals(CLIENT_SCOPES))
                && path.get(2).equals(PROTOCOL_MAPPERS)) {
            return path.subList(0, 4);
        }
        return null;
    }

    private ChangeItem mapperItem(List<Difference> differences, JsonNode previous, JsonNode current) {
        List<String> mapper = List.copyOf(mapperPath(differences.getFirst().path()));
        List<String> details = new ArrayList<>();
        String renamedFrom = null;
        for (Difference difference : differences) {
            if (difference.kind() == DifferenceKind.CHANGED && difference.path().size() == mapper.size() + 1
                    && difference.path().getLast().equals("name")) {
                renamedFrom = Names.text(difference.before());
            } else {
                details.add(mapperDetail(difference, mapper.size(), previous, current));
            }
        }
        String sentence = renamedFrom == null
                ? owner(mapper) + ": protocol mapper " + quoted(mapper.get(3)) + " was changed: " + String.join("; ", details)
                : owner(mapper) + ": protocol mapper " + quoted(renamedFrom) + " was renamed to " + quoted(mapper.get(3))
                        + (details.isEmpty() ? "" : ", and its settings changed: " + String.join("; ", details));
        return new ChangeItem(DifferenceCategory.REALM, DifferenceKind.CHANGED, mapper, CanonicalPath.at(previous, mapper),
                CanonicalPath.at(current, mapper), limit(sentence), differences);
    }

    public static String mapperDetail(Difference difference, int mapperDepth, JsonNode previous, JsonNode current) {
        List<String> rest = difference.path().subList(mapperDepth, difference.path().size());
        List<String> keyPath = rest.size() > 1 && rest.getFirst().equals(CONFIG) ? rest.subList(1, rest.size()) : rest;
        String key = String.join(".", keyPath);
        boolean hidden = Names.hidesValue(keyPath.getLast());
        String note = KeycloakDefaults.isNoise(difference, previous, current) ? NO_EFFECT : "";
        return switch (difference.kind()) {
            case CHANGED -> quoted(key) + " changed" + (hidden ? "" : " from " + value(difference.before()) + " to "
                    + value(difference.after()));
            case ADDED -> quoted(key) + " was set" + (hidden ? "" : " to " + value(difference.after())) + note;
            case REMOVED -> quoted(key) + " was removed" + (hidden ? "" : " (it was " + value(difference.before()) + ")")
                    + note;
        };
    }

    private ChangeItem setItem(List<Difference> differences, JsonNode previous, JsonNode current) {
        Difference first = differences.getFirst();
        ArrayNode values = JsonNodeFactory.instance.arrayNode();
        List<String> texts = new ArrayList<>();
        for (Difference difference : differences) {
            values.add(difference.value());
            texts.add(Names.text(difference.value()));
        }
        boolean added = first.kind() == DifferenceKind.ADDED;
        String sentence = setSubject(first.path(), previous, current) + ": " + differences.size() + " values were "
                + (added ? "added" : "removed") + " (" + Names.listed(texts, LISTED_VALUES) + ")";
        return new ChangeItem(first.category(), first.kind(), first.path(), added ? null : values, added ? values : null,
                limit(sentence), differences);
    }

    private static String setSubject(List<String> path, JsonNode previous, JsonNode current) {
        if (matches(List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES), path)) {
            return "The realm scope mapping of client scope " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, ANY), path)) {
            return "The scope mapping of client scope " + quoted(path.get(1)) + " for client " + quoted(path.get(4));
        }
        if (matches(List.of(CLIENTS, ANY, "defaultClientScopes"), path)) {
            return "The default client scopes of client " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, "optionalClientScopes"), path)) {
            return "The optional client scopes of client " + quoted(path.get(1));
        }
        if (matches(List.of(REALM_DEFAULT_CLIENT_SCOPES, ANY), path)) {
            return "The realm " + (path.get(1).equals(DEFAULT_SCOPES) ? "default" : "optional") + " client scopes";
        }
        return subject(path, previous, current);
    }

    private static String sentence(Difference difference, JsonNode previous, JsonNode current) {
        if (difference.category() == DifferenceCategory.FORMAT) {
            return "The snapshot format changed from " + value(difference.before()) + " to " + value(difference.after())
                    + " after a Canarealm upgrade. This snapshot is the new baseline, and no rules were run for it";
        }
        if (difference.category() == DifferenceCategory.PERMISSION) {
            return permission(difference);
        }
        String specific = difference.element() ? element(difference) : specific(difference);
        return limit(specific != null ? specific : generic(difference, previous, current));
    }

    private static String permission(Difference difference) {
        String section = Names.text(difference.value());
        if (difference.kind() == DifferenceKind.ADDED) {
            return "Canarealm can no longer read the " + sectionLabel(section) + " of this realm: the reader account lost"
                    + " a permission (" + sectionRole(section) + "). This is not a change of the realm itself";
        }
        return "Canarealm can read the " + sectionLabel(section) + " of this realm again: the reader account got its"
                + " permission back";
    }

    private static String sectionLabel(String section) {
        return switch (section) {
            case GROUPS -> "groups";
            case IDENTITY_PROVIDERS -> "identity providers";
            case AUTHENTICATION_FLOWS -> "authentication flows";
            case REQUIRED_ACTIONS -> "required actions";
            case COMPONENTS -> "components";
            default -> quoted(section) + " section";
        };
    }

    private static String sectionRole(String section) {
        return switch (section) {
            case GROUPS -> "groups need view-users or the fine-grained permission 'Groups: view'";
            case IDENTITY_PROVIDERS -> "it needs the realm-management role view-identity-providers";
            case AUTHENTICATION_FLOWS -> "it needs the realm-management role view-realm or view-clients";
            default -> "it needs the realm-management role view-realm";
        };
    }

    private static String element(Difference difference) {
        List<String> path = difference.path();
        boolean added = difference.kind() == DifferenceKind.ADDED;
        String verb = added ? " was added to " : " was removed from ";
        String done = added ? " was added" : " was removed";
        String element = Names.text(difference.value());
        String role = Names.plain(element);
        if (matches(List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES), path)) {
            return "Role " + role + verb + "the realm scope mapping of client scope " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, ANY), path)) {
            return "Client role " + role + " of client " + quoted(path.get(4)) + verb + "the scope mapping of client scope "
                    + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES), path)) {
            return "Role " + role + verb + "the dedicated scope mapping of client " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, ANY), path)) {
            return "Client role " + role + " of client " + quoted(path.get(4)) + verb
                    + "the dedicated scope mapping of client " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, "defaultClientScopes"), path)) {
            return "Client scope " + quoted(element) + verb + "the default client scopes of client " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, "optionalClientScopes"), path)) {
            return "Client scope " + quoted(element) + verb + "the optional client scopes of client " + quoted(path.get(1));
        }
        if (matches(List.of(REALM_DEFAULT_CLIENT_SCOPES, DEFAULT_SCOPES), path)) {
            return "Client scope " + quoted(element) + verb + "the realm default client scopes";
        }
        if (matches(List.of(REALM_DEFAULT_CLIENT_SCOPES, OPTIONAL_SCOPES), path)) {
            return "Client scope " + quoted(element) + verb + "the realm optional client scopes";
        }
        if (matches(List.of(CLIENTS, ANY, "redirectUris"), path)) {
            return "Client " + quoted(path.get(1)) + ": redirect URI " + quoted(element) + done;
        }
        if (matches(List.of(CLIENTS, ANY, "webOrigins"), path)) {
            return "Client " + quoted(path.get(1)) + ": web origin " + quoted(element) + done;
        }
        if (matches(List.of(CLIENTS, ANY, "registeredNodes"), path)) {
            return "Client " + quoted(path.get(1)) + ": cluster node " + quoted(element) + done;
        }
        if (matches(List.of(ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES), path)) {
            return "Role " + role + verb + "the composite roles of realm role " + Names.plain(path.get(1));
        }
        if (matches(List.of(ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, ANY), path)) {
            return "Client role " + role + " of client " + quoted(path.get(4)) + verb + "the composite roles of realm role "
                    + Names.plain(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES), path)) {
            return "Role " + role + verb + "the composite roles of client role " + Names.plain(path.get(3))
                    + " of client " + quoted(path.get(1));
        }
        if (matches(List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, ANY), path)) {
            return "Client role " + role + " of client " + quoted(path.get(6)) + verb
                    + "the composite roles of client role " + Names.plain(path.get(3)) + " of client " + quoted(path.get(1));
        }
        if (matches(List.of(GROUPS, ANY, "realmRoles"), path)) {
            return "Role " + role + verb + "the role mappings of group " + quoted(path.get(1));
        }
        if (matches(List.of(GROUPS, ANY, CLIENT_ROLES, ANY), path)) {
            return "Client role " + role + " of client " + quoted(path.get(3)) + verb + "the role mappings of group "
                    + quoted(path.get(1));
        }
        if (matches(List.of(DEFAULT_GROUPS), path)) {
            return "Group " + quoted(element) + verb + "the default groups";
        }
        if (matches(List.of(REALM, ANY), path)) {
            return "Realm setting " + quoted(path.get(1)) + ": " + quoted(element) + done;
        }
        return null;
    }

    private static String specific(Difference difference) {
        List<String> path = difference.path();
        DifferenceKind kind = difference.kind();
        if (matches(List.of(AUTHENTICATION_FLOWS, ANY, EXECUTIONS), path) && kind == DifferenceKind.CHANGED) {
            return "Authentication flow " + quoted(path.get(1)) + ": its steps changed (" + difference.before().size()
                    + " steps before, " + difference.after().size() + " now)";
        }
        if (kind == DifferenceKind.CHANGED) {
            return renamed(difference);
        }
        String done = kind == DifferenceKind.ADDED ? " was created" : " was deleted";
        if (path.size() == 2) {
            String what = switch (path.get(0)) {
                case CLIENTS -> "Client " + quoted(path.get(1));
                case CLIENT_SCOPES -> "Client scope " + quoted(path.get(1));
                case ROLES -> "Realm role " + Names.plain(path.get(1));
                case IDENTITY_PROVIDERS -> "Identity provider " + quoted(path.get(1));
                case AUTHENTICATION_FLOWS -> "Authentication flow " + quoted(path.get(1));
                case REQUIRED_ACTIONS -> "Required action " + quoted(path.get(1));
                case GROUPS -> "Group " + quoted(path.get(1));
                default -> null;
            };
            return what == null ? null : what + done;
        }
        if (path.size() == 3 && path.get(0).equals(COMPONENTS)) {
            return "Component " + quoted(path.get(2)) + " (" + shortType(path.get(1)) + ")" + done;
        }
        if (mapperPath(path) != null && path.size() == 4) {
            return owner(path) + ": protocol mapper " + quoted(path.get(3)) + done;
        }
        if (path.size() == 4 && path.get(0).equals(CLIENTS) && path.get(2).equals(ROLES)) {
            return "Client " + quoted(path.get(1)) + ": client role " + Names.plain(path.get(3)) + done;
        }
        if (path.size() == 4 && path.get(0).equals(IDENTITY_PROVIDERS) && path.get(2).equals(MAPPERS)) {
            return "Identity provider " + quoted(path.get(1)) + ": mapper " + quoted(path.get(3)) + done;
        }
        return null;
    }

    private static String renamed(Difference difference) {
        List<String> path = difference.path();
        String from = Names.text(difference.before());
        String to = Names.text(difference.after());
        if (path.size() == 3 && path.get(0).equals(CLIENTS) && path.get(2).equals("clientId")) {
            return "Client " + quoted(from) + " was renamed to " + quoted(to);
        }
        if (path.size() == 3 && path.get(0).equals(CLIENT_SCOPES) && path.get(2).equals("name")) {
            return "Client scope " + quoted(from) + " was renamed to " + quoted(to);
        }
        if (path.size() == 3 && path.get(0).equals(ROLES) && path.get(2).equals("name")) {
            return "Realm role " + Names.plain(from) + " was renamed to " + Names.plain(to);
        }
        if (path.size() == 3 && path.get(0).equals(IDENTITY_PROVIDERS) && path.get(2).equals("alias")) {
            return "Identity provider " + quoted(from) + " was renamed to " + quoted(to);
        }
        if (path.size() == 5 && path.get(0).equals(CLIENTS) && path.get(2).equals(ROLES) && path.get(4).equals("name")) {
            return "Client " + quoted(path.get(1)) + ": client role " + Names.plain(from) + " was renamed to "
                    + Names.plain(to);
        }
        if (path.size() == 5 && path.get(0).equals(IDENTITY_PROVIDERS) && path.get(2).equals(MAPPERS)
                && path.get(4).equals("name")) {
            return "Identity provider " + quoted(path.get(1)) + ": mapper " + quoted(from) + " was renamed to " + quoted(to);
        }
        return null;
    }

    private static String generic(Difference difference, JsonNode previous, JsonNode current) {
        String subject = subject(difference.path(), previous, current);
        JsonNode before = difference.before();
        JsonNode after = difference.after();
        String note = KeycloakDefaults.isNoise(difference, previous, current) ? NO_EFFECT : "";
        boolean hidden = Names.hidesValue(difference.path().getLast());
        if (difference.element()) {
            return subject + ": " + (hidden ? "a value" : value(difference.value()))
                    + (difference.kind() == DifferenceKind.ADDED ? " was added" : " was removed");
        }
        return switch (difference.kind()) {
            case CHANGED -> subject + " changed" + (hidden ? "" : " from " + value(before) + " to " + value(after));
            case ADDED -> subject + (after.isContainer() || hidden ? " was added" : " was set to " + value(after)) + note;
            case REMOVED -> subject + " was removed" + (before.isContainer() || hidden ? "" : " (it was " + value(before) + ")")
                    + note;
        };
    }

    private static String subject(List<String> path, JsonNode previous, JsonNode current) {
        String section = path.getFirst();
        if (section.equals(REALM)) {
            if (path.size() >= 3 && path.get(1).equals(ATTRIBUTES)) {
                return "Realm attribute " + quoted(field(path, 2));
            }
            return "Realm setting " + quoted(field(path, 1));
        }
        String owner;
        int from;
        if (section.equals(CLIENTS) && path.size() >= 4 && path.get(2).equals(ROLES)) {
            owner = "Client role " + Names.plain(path.get(3)) + " of client " + quoted(path.get(1));
            from = 4;
        } else if (section.equals(IDENTITY_PROVIDERS) && path.size() >= 4 && path.get(2).equals(MAPPERS)) {
            owner = "Identity provider " + quoted(path.get(1)) + ": mapper " + quoted(path.get(3));
            from = 4;
        } else if (section.equals(AUTHENTICATION_FLOWS) && path.size() >= 4 && path.get(2).equals(EXECUTIONS)
                && CanonicalPath.isIndex(path.get(3))) {
            owner = "Authentication flow " + quoted(path.get(1)) + ": " + step(path, previous, current);
            from = 4;
        } else if (section.equals(COMPONENTS) && path.size() >= 3) {
            owner = "Component " + quoted(path.get(2));
            from = 3;
        } else if (path.size() >= 2 && !section.equals(REALM_DEFAULT_CLIENT_SCOPES)) {
            owner = owner(path);
            from = 2;
        } else {
            return "Setting " + quoted(CanonicalPath.pointer(path));
        }
        String field = field(path, from);
        return field.isEmpty() ? owner : owner + ": setting " + quoted(field);
    }

    private static String owner(List<String> path) {
        return switch (path.getFirst()) {
            case CLIENTS -> "Client " + quoted(path.get(1));
            case CLIENT_SCOPES -> "Client scope " + quoted(path.get(1));
            case ROLES -> "Realm role " + Names.plain(path.get(1));
            case GROUPS -> "Group " + quoted(path.get(1));
            case IDENTITY_PROVIDERS -> "Identity provider " + quoted(path.get(1));
            case AUTHENTICATION_FLOWS -> "Authentication flow " + quoted(path.get(1));
            case REQUIRED_ACTIONS -> "Required action " + quoted(path.get(1));
            default -> quoted(CanonicalPath.pointer(path.subList(0, 2)));
        };
    }

    private static String step(List<String> path, JsonNode previous, JsonNode current) {
        List<String> stepPath = path.subList(0, 4);
        JsonNode name = CanonicalPath.at(current, stepPath).path("displayName");
        if (name.isMissingNode() || name.asString().isEmpty()) {
            name = CanonicalPath.at(previous, stepPath).path("displayName");
        }
        String label = "step " + (Integer.parseInt(path.get(3)) + 1);
        return name.asString().isEmpty() ? label : label + " (" + Names.plain(name.asString()) + ")";
    }

    private static String field(List<String> path, int from) {
        StringBuilder field = new StringBuilder();
        for (String segment : path.subList(from, path.size())) {
            if (CanonicalPath.isIndex(segment)) {
                field.append('[').append(segment).append(']');
            } else {
                if (!field.isEmpty()) {
                    field.append('.');
                }
                field.append(segment);
            }
        }
        return field.toString();
    }

    private static String shortType(String providerType) {
        int dot = providerType.lastIndexOf('.');
        return dot < 0 ? providerType : providerType.substring(dot + 1);
    }

    private static String limit(String sentence) {
        return Names.truncate(sentence, Names.MAX_SENTENCE_LENGTH);
    }
}
