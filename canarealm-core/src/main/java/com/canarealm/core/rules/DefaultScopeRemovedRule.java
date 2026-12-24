// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.describe.Names.plain;
import static com.canarealm.core.describe.Names.quoted;
import static com.canarealm.core.snapshot.CanonicalLayout.ANY;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.rules.RealmFacts.ROLES_SCOPE;

import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.snapshot.CanonicalLayout;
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

public final class DefaultScopeRemovedRule implements Rule {

    public static final String ID = "default-scope-removed";

    private static final List<String> REALM_DEFAULTS = List.of(REALM_DEFAULT_CLIENT_SCOPES, DEFAULT_SCOPES);
    private static final List<String> REALM_OPTIONALS = List.of(REALM_DEFAULT_CLIENT_SCOPES, OPTIONAL_SCOPES);
    private static final List<String> CLIENT_DEFAULTS = List.of(CLIENTS, ANY, DEFAULT_CLIENT_SCOPES);

    private static final String KIND = "kind";
    private static final String SCOPE = "scope";
    private static final String REALM_DEFAULT = "realmDefault";
    private static final String DELETED = "deleted";
    private static final String CLIENT_KIND = "clients";
    private static final String OPTIONAL_CLIENTS = "optionalClients";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<String> sections() {
        return Set.of(CLIENTS, CLIENT_SCOPES, REALM_DEFAULT_CLIENT_SCOPES);
    }

    @Override
    public List<Finding> findings(RuleInput input) {
        List<Difference> differences = input.diff().realmDifferences();
        List<Finding> findings = new ArrayList<>();
        Map<String, List<Difference>> byScope = new LinkedHashMap<>();
        for (Difference difference : differences) {
            List<String> path = difference.path();
            if (difference.kind() != DifferenceKind.REMOVED) {
                continue;
            }
            if (path.size() == 2 && path.getFirst().equals(CLIENT_SCOPES) && !path.get(1).equals(ROLES_SCOPE)) {
                deletedScope(input, path.get(1), differences).ifPresent(findings::add);
                continue;
            }
            String scope = difference.elementText();
            if (scope == null || !RealmFacts.hasClientScope(input.current(), scope)) {
                continue;
            }
            if (path.equals(REALM_DEFAULTS)) {
                findings.add(realmDefault(input, scope, difference, differences));
            } else if (CanonicalLayout.matches(CLIENT_DEFAULTS, path) && RealmFacts.hasClient(input.current(), path.get(1))) {
                byScope.computeIfAbsent(scope, ignored -> new ArrayList<>()).add(difference);
            }
        }
        byScope.forEach((scope, removals) -> findings.add(clientDefaults(input, scope, removals, differences)));
        return findings;
    }

    @Override
    public Resolution resolve(String subjectKey, JsonNode data, RuleInput input) {
        JsonNode current = input.current();
        String scope = data.path(SCOPE).asString("");
        String kind = kind(data);
        if (kind.equals(DELETED)) {
            return resolveDeleted(data, current, scope);
        }
        if (kind.equals(REALM_DEFAULT)) {
            return RealmFacts.hasClientScope(current, scope) && RealmFacts.isRealmDefault(current, scope)
                    ? Resolution.fixed("client scope " + quoted(scope) + " is a realm default client scope again")
                    : Resolution.open();
        }
        List<String> clients = RealmFacts.texts(data.path(CLIENT_KIND));
        List<String> existing = clients.stream().filter(client -> RealmFacts.hasClient(current, client)).toList();
        if (existing.isEmpty()) {
            return Resolution.gone(clients.size() == 1 ? "client " + quoted(clients.getFirst()) + " was deleted"
                    : "the " + clients.size() + " clients were deleted");
        }
        if (!RealmFacts.hasClientScope(current, scope)) {
            return Resolution.open();
        }
        for (String client : existing) {
            if (!RealmFacts.isClientDefault(current, client, scope)) {
                return Resolution.open();
            }
        }
        return Resolution.fixed("client scope " + quoted(scope) + " is a default client scope of "
                + (clients.size() == 1 ? "client " + quoted(clients.getFirst()) : RealmFacts.clientList(existing))
                + " again" + (existing.size() < clients.size() ? " (the other clients were deleted)" : ""));
    }

    @Override
    public Optional<Moved> moved(String subjectKey, JsonNode data, Renames renames) {
        if (!(data instanceof ObjectNode object)) {
            return Optional.empty();
        }
        ObjectNode copy = object.deepCopy();
        copy.put(SCOPE, renames.name(List.of(CLIENT_SCOPES, data.path(SCOPE).asString())));
        for (String list : List.of(CLIENT_KIND, OPTIONAL_CLIENTS)) {
            if (data.path(list).isArray()) {
                ArrayNode renamed = copy.putArray(list);
                data.path(list).forEach(client -> renamed.add(renames.name(List.of(CLIENTS, client.asString()))));
            }
        }
        return copy.equals(data) ? Optional.empty() : Optional.of(new Moved(subject(copy), copy));
    }

    private static Resolution resolveDeleted(JsonNode data, JsonNode current, String scope) {
        if (!RealmFacts.hasClientScope(current, scope)) {
            return Resolution.open();
        }
        if (data.path(REALM_DEFAULT).asBoolean(false) && !RealmFacts.isRealmDefault(current, scope)) {
            return Resolution.open();
        }
        for (String client : RealmFacts.texts(data.path(CLIENT_KIND))) {
            if (RealmFacts.hasClient(current, client) && !RealmFacts.isClientDefault(current, client, scope)) {
                return Resolution.open();
            }
        }
        for (String client : RealmFacts.texts(data.path(OPTIONAL_CLIENTS))) {
            if (RealmFacts.hasClient(current, client) && !RealmFacts.isClientOptional(current, client, scope)
                    && !RealmFacts.isClientDefault(current, client, scope)) {
                return Resolution.open();
            }
        }
        return Resolution.fixed("client scope " + quoted(scope) + " exists again and is assigned where it was before");
    }

    private Finding realmDefault(RuleInput input, String scope, Difference cause, List<Difference> differences) {
        Difference moved = elementChange(differences, REALM_OPTIONALS, scope, DifferenceKind.ADDED);
        List<Difference> causes = moved == null ? List.of(cause) : List.of(cause, moved);
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(KIND, REALM_DEFAULT);
        data.put(SCOPE, scope);
        String title = "Client scope " + quoted(scope) + (moved == null ? " was removed from" : " was moved from")
                + " the realm default client scopes" + (moved == null ? "" : " to the optional ones");
        String explanation = "Keycloak gives the realm default client scopes to every new client. Clients created from"
                + " now on do not get " + quoted(scope) + " as a default scope, so their tokens silently lack"
                + claimsOf(input.current(), scope) + "." + rolesNote(scope) + " Existing clients keep their own default"
                + " scopes. " + RealmFacts.usage(input.current(), scope);
        String fix = "Make " + quoted(scope) + " a realm default client scope again (admin console: Client scopes > set"
                + " the assigned type of " + plain(scope) + " to Default), and check the default scopes of clients"
                + " created since this change.";
        return new Finding(ID, Severity.DANGER, subject(data), title, explanation, fix, causes, data);
    }

    private Finding clientDefaults(RuleInput input, String scope, List<Difference> removals, List<Difference> differences) {
        List<Difference> causes = new ArrayList<>();
        List<String> clients = new ArrayList<>();
        List<String> moved = new ArrayList<>();
        for (Difference removal : removals) {
            String client = removal.path().get(1);
            clients.add(client);
            causes.add(removal);
            Difference added = elementChange(differences, List.of(CLIENTS, client, OPTIONAL_CLIENT_SCOPES), scope,
                    DifferenceKind.ADDED);
            if (added != null) {
                causes.add(added);
                moved.add(client);
            }
        }
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(KIND, CLIENT_KIND);
        data.put(SCOPE, scope);
        ArrayNode list = data.putArray(CLIENT_KIND);
        clients.stream().sorted().forEach(list::add);
        boolean single = clients.size() == 1;
        boolean allMoved = moved.size() == clients.size();
        String verb = allMoved ? " was moved from" : " was removed from";
        String owner = single ? "client " + quoted(clients.getFirst()) : RealmFacts.clientList(clients);
        String title = "Client scope " + quoted(scope) + verb + " the default client scopes of " + owner
                + (allMoved ? (single ? " to its optional ones" : " to their optional ones") : "");
        String explanation = "Keycloak no longer applies " + quoted(scope) + " to the tokens of " + owner
                + (moved.isEmpty() ? "" : " unless the client asks for it with the scope parameter")
                + ", so they silently lack" + claimsOf(input.current(), scope) + "." + rolesNote(scope)
                + RealmFacts.claimEffects(RealmFacts.claimNames(RealmFacts.clientScope(input.current(), scope)));
        boolean bearerOnly = clients.stream().allMatch(client -> RealmFacts.isBearerOnly(input.current(), client));
        if (bearerOnly) {
            explanation += " " + (single ? "This client is" : "These clients are") + " bearer-only and issue no tokens"
                    + " themselves, so the effect is limited.";
        }
        String console = single ? "Clients > " + plain(clients.getFirst()) : "Clients > (each client)";
        String fix = moved.isEmpty()
                ? "Add " + quoted(scope) + " back as a Default client scope (admin console: " + console
                        + " > Client scopes > Add client scope > " + plain(scope) + " > Default)."
                : "Change the assigned type of " + quoted(scope) + " from Optional back to Default (admin console: "
                        + console + " > Client scopes > " + plain(scope) + " > Assigned type)"
                        + (allMoved ? "." : ", or add it back as a Default client scope where it was removed.");
        Severity severity = bearerOnly ? Severity.WARNING : Severity.DANGER;
        return new Finding(ID, severity, subject(data), title, explanation, fix, causes, data);
    }

    private Optional<Finding> deletedScope(RuleInput input, String scope, List<Difference> differences) {
        JsonNode previous = input.previous();
        RealmFacts.Usage usage = RealmFacts.usageLevel(previous, scope);
        if (usage == RealmFacts.Usage.UNUSED) {
            return Optional.empty();
        }
        boolean realmDefault = RealmFacts.isRealmDefault(previous, scope);
        List<String> clients = RealmFacts.clientsWithDefault(previous, scope);
        List<String> optional = RealmFacts.clientsWithOptional(previous, scope);
        List<Difference> causes = new ArrayList<>();
        for (Difference difference : differences) {
            if (difference.kind() == DifferenceKind.REMOVED && scope.equals(difference.elementText())
                    && (difference.path().equals(REALM_DEFAULTS) || difference.path().equals(REALM_OPTIONALS)
                    || CanonicalLayout.matches(CLIENT_DEFAULTS, difference.path())
                    || CanonicalLayout.matches(List.of(CLIENTS, ANY, OPTIONAL_CLIENT_SCOPES), difference.path()))) {
                causes.add(difference);
            } else if (difference.path().equals(List.of(CLIENT_SCOPES, scope))) {
                causes.addFirst(difference);
            }
        }
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(KIND, DELETED);
        data.put(SCOPE, scope);
        data.put(DELETED, true);
        data.put(REALM_DEFAULT, realmDefault);
        ArrayNode clientList = data.putArray(CLIENT_KIND);
        clients.forEach(clientList::add);
        ArrayNode optionalList = data.putArray(OPTIONAL_CLIENTS);
        optional.forEach(optionalList::add);
        boolean isDefault = usage == RealmFacts.Usage.DEFAULT;
        String where = isDefault
                ? (realmDefault ? "a realm default client scope" + (clients.isEmpty() ? "" : " and ") : "")
                        + (clients.isEmpty() ? "" : "a default client scope of " + RealmFacts.clientList(clients))
                : "an optional client scope of " + RealmFacts.clientList(optional);
        String explanation = "Client scope " + quoted(scope) + " was " + where + ". Keycloak removed it from every"
                + " client, so " + (isDefault ? "their tokens silently lack" : "clients that ask for it no longer get")
                + claimsOf(previous, scope) + "." + RealmFacts.claimEffects(RealmFacts.claimNames(
                RealmFacts.clientScope(previous, scope)));
        String fix = "Create the client scope " + quoted(scope) + " again with its protocol mappers (or restore it from a"
                + " realm export) and assign it again where it was before.";
        String title = "Client scope " + quoted(scope) + " was deleted; it was " + (isDefault ? "a default" : "an optional")
                + " client scope";
        return Optional.of(new Finding(ID, isDefault ? Severity.DANGER : Severity.WARNING, subject(data), title,
                explanation, fix, causes, data));
    }

    private static String subject(JsonNode data) {
        String scope = data.path(SCOPE).asString("");
        return switch (kind(data)) {
            case DELETED -> "clientScope:" + scope + "|deleted";
            case REALM_DEFAULT -> "realmDefault:" + scope;
            default -> {
                List<String> clients = RealmFacts.texts(data.path(CLIENT_KIND));
                yield (clients.size() == 1 ? "client:" + clients.getFirst() : "clients:" + String.join(",", clients))
                        + "|defaultScope:" + scope;
            }
        };
    }

    private static String kind(JsonNode data) {
        String kind = data.path(KIND).asString("");
        if (!kind.isEmpty()) {
            return kind;
        }
        if (data.path(DELETED).asBoolean(false)) {
            return DELETED;
        }
        return data.has("client") || data.has(CLIENT_KIND) ? CLIENT_KIND : REALM_DEFAULT;
    }

    private static Difference elementChange(List<Difference> differences, List<String> path, String value,
            DifferenceKind kind) {
        for (Difference difference : differences) {
            if (difference.kind() == kind && difference.path().equals(path) && value.equals(difference.elementText())) {
                return difference;
            }
        }
        return null;
    }

    private static String claimsOf(JsonNode document, String scope) {
        JsonNode owner = RealmFacts.clientScope(document, scope);
        List<String> claims = RealmFacts.claimNames(owner);
        if (!claims.isEmpty()) {
            return " the claims of its protocol mappers (" + String.join(", ", claims) + ")";
        }
        List<String> mappers = RealmFacts.mapperNames(owner);
        return mappers.isEmpty() ? " this scope" : " what its protocol mappers (" + Names.listed(mappers, 5) + ") write";
    }

    private static String rolesNote(String scope) {
        return scope.equals(ROLES_SCOPE) ? " For 'roles' these are realm_access and resource_access, so the tokens carry"
                + " no roles and applications that authorise by role reject the users." : "";
    }
}
