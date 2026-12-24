// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.CONFIG;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_REALM_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.PROTOCOL_MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import com.canarealm.core.describe.Names;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

final class RealmFacts {

    static final String ROLES_SCOPE = "roles";

    static final String ADMIN_API_SCOPE = "kc-admin-api";

    static final String OFFLINE_ACCESS = "offline_access";

    private static final int LISTED_CLIENTS = 3;

    private static final Set<String> BUILT_IN_CLIENTS = Set.of("account", "account-console", "admin-cli", "broker",
            "realm-management", "security-admin-console");

    private static final Map<String, String> IMPLICIT_CLAIMS = Map.of(
            "oidc-sub-mapper", "sub",
            "oidc-allowed-origins-mapper", "allowed-origins",
            "oidc-acr-mapper", "acr",
            "oidc-audience-resolve-mapper", "aud",
            "oidc-audience-mapper", "aud",
            "oidc-admin-api-audience-mapper", "aud",
            "oidc-full-name-mapper", "name",
            "oidc-address-mapper", "address");

    enum Usage {
        DEFAULT,
        OPTIONAL_IN_USE,
        UNUSED
    }

    private RealmFacts() {
    }

    static JsonNode clientScope(JsonNode document, String scope) {
        return document.path(CLIENT_SCOPES).path(scope);
    }

    static boolean hasClientScope(JsonNode document, String scope) {
        return clientScope(document, scope).isObject();
    }

    static boolean hasClient(JsonNode document, String clientId) {
        return document.path(CLIENTS).path(clientId).isObject();
    }

    static boolean isBearerOnly(JsonNode document, String clientId) {
        return document.path(CLIENTS).path(clientId).path("bearerOnly").asBoolean(false);
    }

    static boolean isRealmDefault(JsonNode document, String scope) {
        return contains(document.path(REALM_DEFAULT_CLIENT_SCOPES).path(DEFAULT_SCOPES), scope);
    }

    static boolean isClientDefault(JsonNode document, String clientId, String scope) {
        return contains(document.path(CLIENTS).path(clientId).path(DEFAULT_CLIENT_SCOPES), scope);
    }

    static boolean isClientOptional(JsonNode document, String clientId, String scope) {
        return contains(document.path(CLIENTS).path(clientId).path(OPTIONAL_CLIENT_SCOPES), scope);
    }

    static List<String> clientsWithDefault(JsonNode document, String scope) {
        return clientsWith(document, scope, DEFAULT_CLIENT_SCOPES);
    }

    static List<String> clientsWithOptional(JsonNode document, String scope) {
        return clientsWith(document, scope, OPTIONAL_CLIENT_SCOPES);
    }

    private static List<String> clientsWith(JsonNode document, String scope, String list) {
        List<String> clients = new ArrayList<>();
        for (Map.Entry<String, JsonNode> client : document.path(CLIENTS).properties()) {
            if (contains(client.getValue().path(list), scope)) {
                clients.add(client.getKey());
            }
        }
        return clients;
    }

    static boolean isDefaultAnywhere(JsonNode document, String scope) {
        return isRealmDefault(document, scope) || !clientsWithDefault(document, scope).isEmpty();
    }

    static Usage usageLevel(JsonNode document, String scope) {
        if (isDefaultAnywhere(document, scope)) {
            return Usage.DEFAULT;
        }
        return clientsWithOptional(document, scope).isEmpty() ? Usage.UNUSED : Usage.OPTIONAL_IN_USE;
    }

    static List<String> appClientsFirst(List<String> clients) {
        List<String> ordered = new ArrayList<>(clients);
        ordered.sort(Comparator.comparing(RealmFacts::isBuiltInClient).thenComparing(Comparator.naturalOrder()));
        return ordered;
    }

    static boolean isBuiltInClient(String clientId) {
        return BUILT_IN_CLIENTS.contains(clientId) || clientId.endsWith("-realm");
    }

    static String clientList(List<String> clients) {
        return clients.size() + (clients.size() == 1 ? " client (" : " clients (")
                + Names.listed(appClientsFirst(clients), LISTED_CLIENTS) + ")";
    }

    static String usage(JsonNode document, String scope) {
        boolean realmDefault = isRealmDefault(document, scope);
        List<String> clients = clientsWithDefault(document, scope);
        if (realmDefault && !clients.isEmpty()) {
            return "It is a realm default client scope and a default client scope of " + clientList(clients) + ".";
        }
        if (realmDefault) {
            return "It is a realm default client scope, so every new client gets it.";
        }
        if (!clients.isEmpty()) {
            return "It is a default client scope of " + clientList(clients) + ".";
        }
        List<String> optional = clientsWithOptional(document, scope);
        if (!optional.isEmpty()) {
            return "It is an optional client scope of " + clientList(optional)
                    + ", so it applies when such a client asks for it with the scope parameter.";
        }
        return "It is not a default or optional client scope of any client now.";
    }

    static List<String> restrictedClients(JsonNode document, String scope) {
        List<String> clients = new ArrayList<>();
        for (Map.Entry<String, JsonNode> client : document.path(CLIENTS).properties()) {
            JsonNode value = client.getValue();
            if (!value.path("fullScopeAllowed").asBoolean(true) && !value.path("bearerOnly").asBoolean(false)
                    && (contains(value.path(DEFAULT_CLIENT_SCOPES), scope)
                    || contains(value.path(OPTIONAL_CLIENT_SCOPES), scope))) {
                clients.add(client.getKey());
            }
        }
        return clients;
    }

    static JsonNode mapped(JsonNode document, String scope, String client) {
        JsonNode mappings = clientScope(document, scope).path(SCOPE_MAPPINGS);
        return client == null ? mappings.path(MAPPED_REALM_ROLES) : mappings.path(MAPPED_CLIENT_ROLES).path(client);
    }

    static List<String> mappedRoles(JsonNode document, String scope) {
        List<String> roles = new ArrayList<>();
        JsonNode mappings = clientScope(document, scope).path(SCOPE_MAPPINGS);
        mappings.path(MAPPED_REALM_ROLES).forEach(role -> roles.add(role.asString()));
        for (Map.Entry<String, JsonNode> client : mappings.path(MAPPED_CLIENT_ROLES).properties()) {
            client.getValue().forEach(role -> roles.add(client.getKey() + "/" + role.asString()));
        }
        return roles;
    }

    static boolean isBuiltInMapping(String scope, String client, String role) {
        return scope.equals(OFFLINE_ACCESS) && client == null && role.equals(OFFLINE_ACCESS);
    }

    static boolean isDefaultRole(JsonNode document, String client, String role) {
        String defaultRole = defaultRoleName(document);
        if (defaultRole.isEmpty()) {
            return false;
        }
        if (client == null && role.equals(defaultRole)) {
            return true;
        }
        JsonNode composites = document.path("roles").path(defaultRole).path("composites");
        JsonNode roles = client == null ? composites.path(MAPPED_REALM_ROLES) : composites.path(MAPPED_CLIENT_ROLES).path(client);
        return contains(roles, role);
    }

    static String defaultRoleName(JsonNode document) {
        return document.path(REALM).path("defaultRole").path("name").asString("");
    }

    static List<String> mapperNames(JsonNode owner) {
        return new ArrayList<>(new TreeSet<>(owner.path(PROTOCOL_MAPPERS).propertyNames()));
    }

    static String claimOf(JsonNode mapper) {
        String claim = mapper.path(CONFIG).path("claim.name").asString("");
        if (claim.isEmpty()) {
            claim = IMPLICIT_CLAIMS.getOrDefault(mapper.path("protocolMapper").asString(""), "");
        }
        return claim.replace("${client_id}", "<client id>");
    }

    static List<String> claimNames(JsonNode owner) {
        List<String> claims = new ArrayList<>();
        for (JsonNode mapper : owner.path(PROTOCOL_MAPPERS)) {
            String claim = claimOf(mapper);
            if (!claim.isEmpty() && !claims.contains(claim)) {
                claims.add(claim);
            }
        }
        claims.sort(null);
        return claims;
    }

    static String claimEffects(List<String> claims) {
        StringBuilder text = new StringBuilder();
        if (claims.contains("sub")) {
            text.append(" Without 'sub' most client libraries and the userinfo endpoint reject the tokens.");
        }
        if (claims.contains("allowed-origins")) {
            text.append(" Without 'allowed-origins' browser applications get CORS errors when they call APIs with these"
                    + " tokens.");
        }
        if (claims.contains("aud")) {
            text.append(" Services that check the audience ('aud') reject the tokens.");
        }
        return text.toString();
    }

    static String mapperSummary(JsonNode mapper) {
        String type = mapper.path("protocolMapper").asString("");
        String claim = claimOf(mapper);
        StringBuilder text = new StringBuilder();
        if (!type.isEmpty()) {
            text.append("type ").append(type);
        }
        if (!claim.isEmpty()) {
            text.append(text.isEmpty() ? "" : ", ").append("claim ").append(claim);
        }
        return text.toString();
    }

    static String mapperSettings(JsonNode mapper) {
        List<String> settings = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : mapper.path(CONFIG).properties()) {
            String key = entry.getKey();
            settings.add(Names.quoted(key) + " = " + (Names.hidesValue(key) ? "(hidden)" : Names.value(entry.getValue())));
        }
        return settings.isEmpty() ? "no settings" : String.join(", ", settings);
    }

    static boolean contains(JsonNode array, String value) {
        for (JsonNode element : array) {
            if (element.isString() && element.stringValue().equals(value)) {
                return true;
            }
        }
        return false;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : null;
    }

    static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }
}
