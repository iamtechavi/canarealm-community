// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.describe.Names.plain;
import static com.canarealm.core.describe.Names.quoted;
import static com.canarealm.core.snapshot.CanonicalLayout.ANY;
import static com.canarealm.core.snapshot.RealmDocument.ATTRIBUTES;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_REALM_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.PROTOCOL_MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;
import static com.canarealm.core.rules.RealmFacts.ADMIN_API_SCOPE;
import static com.canarealm.core.rules.RealmFacts.ROLES_SCOPE;

import com.canarealm.core.describe.ChangeDescriber;
import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.diff.KeycloakDefaults;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.snapshot.CanonicalLayout;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class ScopeMappingRule implements Rule {

    public static final String ID = "scope-mapping";

    private static final List<String> REALM_MAPPING = List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES);
    private static final List<String> CLIENT_MAPPING =
            List.of(CLIENT_SCOPES, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, ANY);
    private static final List<String> ROLES_SCOPE_PATH = List.of(CLIENT_SCOPES, ROLES_SCOPE);

    private static final Set<String> COSMETIC_FIELDS = Set.of("description", "name");
    private static final Set<String> COSMETIC_ATTRIBUTES =
            Set.of("consent.screen.text", "display.on.consent.screen", "gui.order");

    private static final String KIND = "kind";
    private static final String ROLE = "role";
    private static final String DELETED = "deleted";
    private static final String MAPPER = "mapper";
    private static final String SETTING = "setting";
    private static final String STATE = "state";
    private static final String BEFORE = "before";
    private static final String POINTER = "pointer";
    private static final String SCOPE = "scope";
    private static final String CLIENT = "client";

    private static final String CLOSED_WHEN = " The problem is closed when a later snapshot has the previous state again.";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<String> sections() {
        return Set.of(REALM, CLIENTS, CLIENT_SCOPES, REALM_DEFAULT_CLIENT_SCOPES, ROLES);
    }

    @Override
    public List<Finding> findings(RuleInput input) {
        List<Finding> findings = new ArrayList<>();
        Map<String, List<Difference>> rolesScope = new LinkedHashMap<>();
        for (Difference difference : input.diff().realmDifferences()) {
            List<String> path = difference.path();
            if (difference.element() && difference.kind() == DifferenceKind.ADDED
                    && (CanonicalLayout.matches(REALM_MAPPING, path) || CanonicalLayout.matches(CLIENT_MAPPING, path))) {
                mappingFinding(input, difference).ifPresent(findings::add);
            } else if (isRolesScopeChange(difference, input)) {
                rolesScope.computeIfAbsent(rolesScopeTarget(path), ignored -> new ArrayList<>()).add(difference);
            }
        }
        rolesScope.forEach((target, causes) -> findings.add(rolesScopeFinding(input, target, causes)));
        return findings;
    }

    @Override
    public Resolution resolve(String subjectKey, JsonNode data, RuleInput input) {
        JsonNode current = input.current();
        String scope = data.path(SCOPE).asString("");
        String kind = kind(data);
        if (kind.equals(ROLE)) {
            return resolveRole(data, current, scope);
        }
        if (kind.equals(DELETED)) {
            return resolveDeleted(data, current);
        }
        if (!RealmFacts.hasClientScope(current, scope)) {
            return Resolution.gone("client scope " + quoted(scope) + " was deleted");
        }
        List<String> path = CanonicalPath.segments(data.path(POINTER).asString());
        JsonNode now = CanonicalPath.at(current, path);
        JsonNode before = data.path(BEFORE);
        if (kind.equals(SETTING)) {
            boolean back = before.isMissingNode() ? now.isMissingNode() : before.equals(now);
            return back ? Resolution.fixed("setting " + quoted(field(path)) + " of client scope " + quoted(scope)
                    + " has its previous value again") : Resolution.open();
        }
        String mapper = path.getLast();
        if (before.isMissingNode()) {
            return now.isMissingNode()
                    ? Resolution.fixed("protocol mapper " + quoted(mapper) + " is no longer in client scope " + quoted(scope))
                    : Resolution.open();
        }
        if (now.isMissingNode()) {
            return Resolution.open();
        }
        if (KeycloakDefaults.sameMapper(before, now)) {
            return Resolution.fixed("protocol mapper " + quoted(mapper) + " of client scope " + quoted(scope)
                    + " has its previous settings again");
        }
        if (data.path(STATE).asString("").equals(DELETED)) {
            String differences = RealmFacts.mapperSettings(before);
            Finding changed = recreatedFinding(input, path, before, now);
            return Resolution.fixed("a protocol mapper named " + quoted(mapper) + " exists again in client scope "
                    + quoted(scope) + ", but with other settings than before (previous settings: " + differences + ")",
                    changed);
        }
        return Resolution.open();
    }

    @Override
    public JsonNode carryOver(JsonNode openData, JsonNode newData) {
        String kind = kind(newData);
        if (!(newData instanceof ObjectNode data) || !(kind.equals(MAPPER) || kind.equals(SETTING))
                || !kind.equals(kind(openData))) {
            return newData;
        }
        ObjectNode merged = data.deepCopy();
        if (openData.has(BEFORE)) {
            merged.set(BEFORE, openData.get(BEFORE).deepCopy());
        } else {
            merged.remove(BEFORE);
        }
        return merged;
    }

    @Override
    public Optional<Moved> moved(String subjectKey, JsonNode data, Renames renames) {
        if (!(data instanceof ObjectNode object)) {
            return Optional.empty();
        }
        ObjectNode copy = object.deepCopy();
        String kind = kind(data);
        if (kind.equals(ROLE)) {
            String scope = data.path(SCOPE).asString();
            String client = RealmFacts.text(data, CLIENT);
            String role = data.path(ROLE).asString();
            copy.put(SCOPE, renames.name(List.of(CLIENT_SCOPES, scope)));
            if (client == null) {
                copy.put(ROLE, renames.name(List.of(ROLES, role)));
            } else {
                List<String> renamed = renames.apply(List.of(CLIENTS, client, ROLES, role));
                copy.put(CLIENT, renamed.get(1));
                copy.put(ROLE, renamed.get(3));
            }
        } else if (kind.equals(MAPPER) || kind.equals(SETTING)) {
            List<String> path = renames.apply(CanonicalPath.segments(data.path(POINTER).asString()));
            copy.put(POINTER, CanonicalPath.pointer(path));
            copy.put(SCOPE, path.get(1));
        }
        return copy.equals(data) ? Optional.empty() : Optional.of(new Moved(subject(copy), copy));
    }

    private static Resolution resolveRole(JsonNode data, JsonNode current, String scope) {
        String client = RealmFacts.text(data, CLIENT);
        String role = data.path(ROLE).asString();
        if (!RealmFacts.hasClientScope(current, scope)) {
            return Resolution.gone("client scope " + quoted(scope) + " was deleted");
        }
        if (client != null && !RealmFacts.hasClient(current, client)) {
            return Resolution.gone("client " + quoted(client) + " was deleted, and with it its role " + plain(role));
        }
        if (RealmFacts.contains(RealmFacts.mapped(current, scope, client), role)) {
            return Resolution.open();
        }
        List<String> others = RealmFacts.mappedRoles(current, scope);
        return Resolution.fixed(roleText(client, role) + " is no longer in the scope mapping of client scope "
                + quoted(scope) + (others.isEmpty()
                ? ", so the scope applies to every user and service account again"
                : "; the scope still has role scope mappings (" + Names.listed(others, 5) + "), see their own problems"));
    }

    private static Resolution resolveDeleted(JsonNode data, JsonNode current) {
        if (!RealmFacts.hasClientScope(current, ROLES_SCOPE)) {
            return Resolution.open();
        }
        JsonNode scope = RealmFacts.clientScope(current, ROLES_SCOPE);
        for (Map.Entry<String, JsonNode> mapper : data.path("mappers").properties()) {
            JsonNode now = scope.path(PROTOCOL_MAPPERS).path(mapper.getKey());
            if (!now.isObject() || !KeycloakDefaults.sameMapper(mapper.getValue(), now)) {
                return Resolution.open();
            }
        }
        if (data.path("realmDefault").asBoolean(false) && !RealmFacts.isRealmDefault(current, ROLES_SCOPE)) {
            return Resolution.open();
        }
        for (JsonNode client : data.path(CLIENTS)) {
            String clientId = client.asString();
            if (RealmFacts.hasClient(current, clientId) && !RealmFacts.isClientDefault(current, clientId, ROLES_SCOPE)) {
                return Resolution.open();
            }
        }
        return Resolution.fixed("client scope 'roles' exists again with its protocol mappers and is a default client"
                + " scope where it was before");
    }

    private Optional<Finding> mappingFinding(RuleInput input, Difference difference) {
        List<String> path = difference.path();
        String scope = path.get(1);
        String client = path.size() == 5 ? path.get(4) : null;
        String role = difference.elementText();
        if (role == null || RealmFacts.isBuiltInMapping(scope, client, role)) {
            return Optional.empty();
        }
        RealmFacts.Usage usage = RealmFacts.usageLevel(input.current(), scope);
        if (usage == RealmFacts.Usage.UNUSED) {
            return Optional.empty();
        }
        String roleText = roleText(client, role);
        List<String> before = RealmFacts.mappedRoles(input.previous(), scope);
        StringBuilder explanation = new StringBuilder(before.isEmpty()
                ? restrictedExplanation(input, scope, roleText)
                : stillRestrictedExplanation(input, scope, before));
        List<String> restricted = RealmFacts.restrictedClients(input.current(), scope);
        if (!restricted.isEmpty()) {
            explanation.append(" Besides deciding who gets the scope, a role scope mapping also lets the mapped role into")
                    .append(" the tokens of clients that have Full scope allowed turned off: for ")
                    .append(RealmFacts.clientList(restricted)).append(", the tokens of users who hold ").append(roleText)
                    .append(" can now carry it.");
        }
        explanation.append(' ').append(RealmFacts.usage(input.current(), scope));
        if (RealmFacts.isDefaultRole(input.current(), client, role)) {
            explanation.append(" Role ").append(plain(role)).append(" is one of the default roles of the realm (")
                    .append(quoted(RealmFacts.defaultRoleName(input.current())))
                    .append("), so most users and service accounts hold it; only those without it lose the scope.");
        }
        String fix = "Remove " + roleText + " from the scope mapping of client scope " + quoted(scope)
                + " (admin console: Client scopes > " + plain(scope) + " > Scope > select the role > Unassign)."
                + " A role scope mapping on a client scope decides who gets the scope, and for clients with Full scope"
                + " allowed turned off it also lets the mapped role into their tokens. Removing it restores the previous"
                + " token content. To give a role to the tokens of one client only, use that client's dedicated scope.";
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(KIND, ROLE);
        data.put(SCOPE, scope);
        if (client != null) {
            data.put(CLIENT, client);
        }
        data.put(ROLE, role);
        String title = (client == null ? "Role " + plain(role) : "Client role " + plain(role) + " of client " + quoted(client))
                + " was added to client scope " + quoted(scope);
        Severity severity = usage == RealmFacts.Usage.DEFAULT ? Severity.DANGER : Severity.WARNING;
        return Optional.of(new Finding(ID, severity, subject(data), title, explanation.toString(), fix,
                List.of(difference), data));
    }

    private static String roleText(String client, String role) {
        return client == null ? "role " + plain(role) : "client role " + plain(role) + " of client " + quoted(client);
    }

    private static String restrictedExplanation(RuleInput input, String scope, String roleText) {
        return "Client scope " + quoted(scope) + " had no role scope mappings, so Keycloak applied it to every user and"
                + " service account. Now it applies the scope only to those who hold " + roleText
                + " (directly, through a group or through a composite role). Everyone else silently loses the whole scope"
                + " in new and refreshed tokens" + lostScope(input, scope);
    }

    private static String stillRestrictedExplanation(RuleInput input, String scope, List<String> before) {
        List<String> now = RealmFacts.mappedRoles(input.current(), scope);
        return "Client scope " + quoted(scope) + " already had role scope mappings before this change ("
                + Names.listed(before, 5) + "), so Keycloak applied it only to users and service accounts that hold one of"
                + " the mapped roles. It now applies it only to holders of one of " + Names.listed(now, 5)
                + ". Everyone else does not get the scope in new and refreshed tokens" + lostScope(input, scope);
    }

    private static String lostScope(RuleInput input, String scope) {
        JsonNode owner = RealmFacts.clientScope(input.current(), scope);
        List<String> mappers = RealmFacts.mapperNames(owner);
        StringBuilder text = new StringBuilder();
        if (mappers.isEmpty()) {
            text.append(", and the scope disappears from their scope claim.");
        } else {
            List<String> claims = RealmFacts.claimNames(owner);
            text.append(": its protocol mappers (").append(Names.listed(mappers, 5))
                    .append(") no longer run for them, so the claims they write disappear")
                    .append(claims.isEmpty() ? "." : " (" + String.join(", ", claims) + ").");
            if (scope.equals(ROLES_SCOPE)) {
                text.append(" Tokens without realm_access and resource_access carry no roles at all, so applications that")
                        .append(" authorise by role or check the audience reject these users.");
            } else {
                text.append(RealmFacts.claimEffects(claims));
            }
        }
        if (scope.equals(ADMIN_API_SCOPE)) {
            text.append(" Clients that call the admin API with this scope, including Canarealm's reader, are then")
                    .append(" rejected with HTTP 401.");
        }
        return text.toString();
    }

    private static boolean isRolesScopeChange(Difference difference, RuleInput input) {
        List<String> path = difference.path();
        if (!CanonicalPath.startsWith(path, ROLES_SCOPE_PATH)
                || KeycloakDefaults.isNoise(difference, input.previous(), input.current())) {
            return false;
        }
        if (path.size() == 2) {
            return difference.kind() == DifferenceKind.REMOVED;
        }
        String field = path.get(2);
        if (field.equals(SCOPE_MAPPINGS) || COSMETIC_FIELDS.contains(field)) {
            return false;
        }
        if (field.equals(PROTOCOL_MAPPERS) && path.size() == 5 && path.get(4).equals("name")) {
            return false;
        }
        return !(field.equals(ATTRIBUTES) && path.size() >= 4 && COSMETIC_ATTRIBUTES.contains(path.get(3)));
    }

    private static String rolesScopeTarget(List<String> path) {
        if (path.size() == 2) {
            return DELETED;
        }
        if (path.get(2).equals(PROTOCOL_MAPPERS) && path.size() >= 4) {
            return MAPPER + " " + CanonicalPath.pointer(path.subList(0, 4));
        }
        return SETTING + " " + CanonicalPath.pointer(path);
    }

    private Finding rolesScopeFinding(RuleInput input, String target, List<Difference> causes) {
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(SCOPE, ROLES_SCOPE);
        if (target.equals(DELETED)) {
            return deletedFinding(input, causes, data);
        }
        String pointer = target.substring(target.indexOf(' ') + 1);
        List<String> path = CanonicalPath.segments(pointer);
        JsonNode before = CanonicalPath.at(input.previous(), path);
        JsonNode after = CanonicalPath.at(input.current(), path);
        data.put(POINTER, pointer);
        if (!before.isMissingNode()) {
            data.set(BEFORE, before.deepCopy());
        }
        if (target.startsWith(MAPPER)) {
            data.put(KIND, MAPPER);
            String mapper = path.get(3);
            if (before.isMissingNode()) {
                data.put(STATE, "added");
                return new Finding(ID, Severity.DANGER, subject(data),
                        "Protocol mapper " + quoted(mapper) + " was added to client scope 'roles'",
                        "Every token of every client that uses the 'roles' scope now gets what this mapper writes ("
                                + RealmFacts.mapperSummary(after) + "). It can replace or hide the role claims"
                                + " realm_access and resource_access. " + RealmFacts.usage(input.current(), ROLES_SCOPE),
                        "Delete the mapper again if it was not intended (Client scopes > roles > Mappers)." + CLOSED_WHEN,
                        causes, data);
            }
            if (after.isMissingNode()) {
                data.put(STATE, DELETED);
                return new Finding(ID, Severity.DANGER, subject(data),
                        "Protocol mapper " + quoted(mapper) + " was deleted from client scope 'roles'",
                        "Tokens of every client that uses the 'roles' scope no longer contain what this mapper wrote ("
                                + RealmFacts.mapperSummary(before) + "). Applications that authorise by role or check"
                                + " the audience can reject every user. " + RealmFacts.usage(input.current(), ROLES_SCOPE),
                        "Re-create the mapper " + quoted(mapper) + " in client scope 'roles' with its previous settings ("
                                + RealmFacts.mapperSettings(before) + "): Client scopes > roles > Mappers > Add mapper >"
                                + " By configuration." + CLOSED_WHEN,
                        causes, data);
            }
            data.put(STATE, "changed");
            return changedFinding(input, mapper, before, causes, data,
                    "Protocol mapper " + quoted(mapper) + " of client scope 'roles' was changed",
                    "Its settings changed: " + details(causes, 4, input) + ".");
        }
        data.put(KIND, SETTING);
        String field = field(path);
        return new Finding(ID, Severity.DANGER, subject(data),
                "Client scope 'roles' was changed: setting " + quoted(field),
                "The 'roles' scope writes the role claims of every token, so a change of its settings reaches every"
                        + " client that uses it. " + details(causes, 2, input) + ". "
                        + RealmFacts.usage(input.current(), ROLES_SCOPE),
                "Set " + quoted(field) + " back to " + (before.isMissingNode() ? "not set" : Names.value(before))
                        + " unless the change is intended." + CLOSED_WHEN,
                causes, data);
    }

    private static Finding changedFinding(RuleInput input, String mapper, JsonNode before, List<Difference> causes,
            ObjectNode data, String title, String what) {
        return new Finding(ID, Severity.DANGER, subject(data), title,
                "The 'roles' scope writes the role claims of every token, so this change reaches every client that"
                        + " uses it. " + what + " " + RealmFacts.usage(input.current(), ROLES_SCOPE),
                "Set the mapper " + quoted(mapper) + " back to its previous settings (" + RealmFacts.mapperSettings(before)
                        + ") unless the change is intended." + CLOSED_WHEN,
                causes, data);
    }

    private static Finding recreatedFinding(RuleInput input, List<String> path, JsonNode before, JsonNode now) {
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(SCOPE, path.get(1));
        data.put(POINTER, CanonicalPath.pointer(path));
        data.set(BEFORE, before.deepCopy());
        data.put(KIND, MAPPER);
        data.put(STATE, "changed");
        List<Difference> causes = new ArrayList<>();
        for (Difference difference : input.diff().realmDifferences()) {
            if (CanonicalPath.startsWith(difference.path(), path) || CanonicalPath.startsWith(path, difference.path())) {
                causes.add(difference);
            }
        }
        String mapper = path.getLast();
        return changedFinding(input, mapper, before, causes, data,
                "Protocol mapper " + quoted(mapper) + " of client scope 'roles' was re-created with other settings",
                "It now has these settings: " + RealmFacts.mapperSettings(now) + ".");
    }

    private Finding deletedFinding(RuleInput input, List<Difference> causes, ObjectNode data) {
        data.put(KIND, DELETED);
        JsonNode previous = input.previous();
        data.set("mappers", RealmFacts.clientScope(previous, ROLES_SCOPE).path(PROTOCOL_MAPPERS).deepCopy());
        data.put("realmDefault", RealmFacts.isRealmDefault(previous, ROLES_SCOPE));
        List<String> clients = RealmFacts.clientsWithDefault(previous, ROLES_SCOPE);
        ArrayNode list = data.putArray(CLIENTS);
        clients.forEach(list::add);
        return new Finding(ID, Severity.DANGER, subject(data), "Client scope 'roles' was deleted",
                "The built-in client scope 'roles' holds the protocol mappers that write realm_access,"
                        + " resource_access and the role-based audiences of every token. Without it no token of any"
                        + " client carries roles, and applications that authorise by role reject every user.",
                "Create the client scope 'roles' again with the mappers 'realm roles', 'client roles' and 'audience"
                        + " resolve' (or restore it from a realm export), make it a realm default client scope and add"
                        + " it as a default scope to the clients that had it (" + RealmFacts.clientList(clients) + ").",
                causes, data);
    }

    private static String subject(JsonNode data) {
        String scope = data.path(SCOPE).asString("");
        String prefix = "clientScope:" + scope + "|";
        return switch (kind(data)) {
            case ROLE -> {
                String client = RealmFacts.text(data, CLIENT);
                String role = data.path(ROLE).asString();
                yield prefix + (client == null ? "realmRole:" + role : "clientRole:" + client + "/" + role);
            }
            case MAPPER -> prefix + "mapper:" + CanonicalPath.segments(data.path(POINTER).asString()).getLast();
            case SETTING -> prefix + "setting:" + field(CanonicalPath.segments(data.path(POINTER).asString()));
            default -> prefix + DELETED;
        };
    }

    private static String kind(JsonNode data) {
        String kind = data.path(KIND).asString("");
        return kind.isEmpty() && data.has(ROLE) ? ROLE : kind;
    }

    private static String field(List<String> path) {
        return String.join(".", path.subList(2, path.size()));
    }

    private static String details(List<Difference> causes, int depth, RuleInput input) {
        List<String> details = new ArrayList<>();
        for (Difference cause : causes) {
            details.add(ChangeDescriber.mapperDetail(cause, depth, input.previous(), input.current()));
        }
        return String.join("; ", details);
    }
}
