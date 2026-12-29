// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.RealmDocument.AUTHENTICATION_FLOWS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.COMPONENTS;
import static com.canarealm.core.snapshot.RealmDocument.COMPOSITES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.EXECUTIONS;
import static com.canarealm.core.snapshot.RealmDocument.EXECUTION_CONFIG;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.IDENTITY_PROVIDERS;
import static com.canarealm.core.snapshot.RealmDocument.MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.NOT_VISIBLE;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REQUIRED_ACTIONS;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.IncompleteRealmReadException;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class RealmCollector implements SnapshotSource {

    public static final int DEFAULT_PAGE_SIZE = 100;

    static final int MAX_ITEMS_PER_LIST = 100_000;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final KeycloakAdminApi api;
    private final int pageSize;
    private final Function<String, String> roleText;
    private final String guide;

    public RealmCollector(KeycloakAdminApi api) {
        this(api, DEFAULT_PAGE_SIZE);
    }

    public RealmCollector(KeycloakAdminApi api, int pageSize) {
        this(api, pageSize, RealmCollector::realmManagementRole);
    }

    public RealmCollector(KeycloakAdminApi api, int pageSize, Function<String, String> roleText) {
        this(api, pageSize, roleText, "docs/reader-permissions.md");
    }

    public RealmCollector(KeycloakAdminApi api, int pageSize, Function<String, String> roleText, String guide) {
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be at least 1");
        }
        this.api = api;
        this.pageSize = pageSize;
        this.roleText = roleText;
        this.guide = guide;
    }

    public static String realmManagementRole(String role) {
        return "the realm-management role " + role;
    }

    public static Function<String, String> masterRealmRole(String realm) {
        return role -> "the role " + role + " of client '" + realm + "-realm' in realm master";
    }

    @Override
    public ObjectNode collect() {
        ObjectNode document = NODES.objectNode();
        Set<String> notVisible = new TreeSet<>();
        document.set(REALM, realm());
        document.set(CLIENTS, required("clients", "view-clients", this::clients));
        document.set(CLIENT_SCOPES, required("client scopes", "view-clients", this::clientScopes));
        document.set(DEFAULT_CLIENT_SCOPES, required("realm default client scopes", "view-clients",
                () -> list(AdminRequest.of("default-default-client-scopes"))));
        document.set(OPTIONAL_CLIENT_SCOPES, required("realm optional client scopes", "view-clients",
                () -> list(AdminRequest.of("default-optional-client-scopes"))));
        document.set(ROLES, required("realm roles", "view-realm",
                () -> withComposites(pages(AdminRequest.of("roles").with("briefRepresentation", false)))));
        if (!groups(document)) {
            notVisible.add(GROUPS);
        }
        optional(document, notVisible, IDENTITY_PROVIDERS, this::identityProviders);
        optional(document, notVisible, AUTHENTICATION_FLOWS, this::authenticationFlows);
        optional(document, notVisible, REQUIRED_ACTIONS, () -> list(AdminRequest.of("authentication", "required-actions")));
        optional(document, notVisible, COMPONENTS, () -> list(AdminRequest.of("components")));
        ArrayNode hidden = document.putArray(NOT_VISIBLE);
        notVisible.forEach(hidden::add);
        return document;
    }

    private ObjectNode realm() {
        AdminRequest request = AdminRequest.of();
        JsonNode realm = required("realm settings", "view-realm", () -> api.get(request));
        if (!realm.isObject()) {
            throw new KeycloakApiException(request + " did not return a realm representation");
        }
        if (!realm.has("accessTokenLifespan")) {
            throw new IncompleteRealmReadException(request + " returned only " + realm.size()
                    + " fields instead of the full realm settings: the reader client needs " + roleText.apply("view-realm")
                    + " (see " + guide + ")");
        }
        return (ObjectNode) realm;
    }

    private ArrayNode clients() {
        ArrayNode clients = pages(AdminRequest.of("clients"));
        for (JsonNode node : clients) {
            ObjectNode client = (ObjectNode) node;
            String id = client.path("id").asString();
            client.set(SCOPE_MAPPINGS, object(AdminRequest.of("clients", id, "scope-mappings")));
            client.set(ROLES, withComposites(pages(AdminRequest.of("clients", id, "roles")
                    .with("briefRepresentation", false))));
        }
        return clients;
    }

    private ArrayNode clientScopes() {
        ArrayNode scopes = list(AdminRequest.of("client-scopes"));
        for (JsonNode node : scopes) {
            ObjectNode scope = (ObjectNode) node;
            scope.set(SCOPE_MAPPINGS, object(AdminRequest.of("client-scopes", scope.path("id").asString(), "scope-mappings")));
        }
        return scopes;
    }

    private ArrayNode withComposites(ArrayNode roles) {
        for (JsonNode node : roles) {
            if (node.path("composite").asBoolean()) {
                ((ObjectNode) node).set(COMPOSITES,
                        list(AdminRequest.of("roles-by-id", node.path("id").asString(), "composites")));
            }
        }
        return roles;
    }

    private boolean groups(ObjectNode document) {
        try {
            ArrayNode groups = pages(AdminRequest.of("groups").with("briefRepresentation", false));
            if (groups.isEmpty() && !confirmedEmpty()) {
                return false;
            }
            ArrayNode all = NODES.arrayNode();
            addWithSubGroups(groups, all);
            ArrayNode defaultGroups = list(AdminRequest.of("default-groups"));
            document.set(GROUPS, all);
            document.set(DEFAULT_GROUPS, defaultGroups);
            return true;
        } catch (KeycloakAccessDeniedException e) {
            return false;
        }
    }

    private boolean confirmedEmpty() {
        try {
            return object(AdminRequest.of("groups", "count")).path("count").asLong(-1) == 0;
        } catch (KeycloakAccessDeniedException e) {
            return false;
        }
    }

    private void addWithSubGroups(ArrayNode groups, ArrayNode all) {
        for (JsonNode group : groups) {
            all.add(group);
            if (group.path("subGroupCount").asLong(1) > 0) {
                addWithSubGroups(pages(AdminRequest.of("groups", group.path("id").asString(), "children")
                        .with("briefRepresentation", false)), all);
            }
        }
    }

    private ArrayNode identityProviders() {
        ArrayNode providers = pages(AdminRequest.of("identity-provider", "instances"));
        for (JsonNode node : providers) {
            ((ObjectNode) node).set(MAPPERS,
                    list(AdminRequest.of("identity-provider", "instances", node.path("alias").asString(), "mappers")));
        }
        return providers;
    }

    private ArrayNode authenticationFlows() {
        ArrayNode flows = list(AdminRequest.of("authentication", "flows"));
        for (JsonNode flow : flows) {
            ArrayNode executions = list(AdminRequest.of("authentication", "flows", flow.path("alias").asString(), "executions"));
            for (JsonNode execution : executions) {
                String configId = execution.path("authenticationConfig").asString();
                if (!configId.isEmpty()) {
                    ((ObjectNode) execution).set(EXECUTION_CONFIG, object(AdminRequest.of("authentication", "config", configId)));
                }
            }
            ((ObjectNode) flow).set(EXECUTIONS, executions);
        }
        return flows;
    }

    private ArrayNode pages(AdminRequest request) {
        ArrayNode items = NODES.arrayNode();
        Set<String> seen = new HashSet<>();
        for (int first = 0; ; first += pageSize) {
            ArrayNode page = list(request.with("first", first).with("max", pageSize));
            int added = 0;
            for (JsonNode item : page) {
                if (seen.add(identity(item))) {
                    items.add(item);
                    added++;
                }
            }
            if (items.size() > MAX_ITEMS_PER_LIST) {
                throw new KeycloakApiException(request + " returned more than " + MAX_ITEMS_PER_LIST + " items");
            }
            if (page.size() != pageSize) {
                return items;
            }
            if (added == 0) {
                throw new KeycloakApiException(request + " returned the same " + pageSize
                        + " items again for first=" + first + "; the server seems to ignore 'first', so the list"
                        + " cannot be read completely");
            }
        }
    }

    private static String identity(JsonNode item) {
        for (String field : List.of("id", "internalId", "alias")) {
            String value = item.path(field).asString();
            if (!value.isEmpty()) {
                return field + ":" + value;
            }
        }
        return CanonicalJson.write(item);
    }

    private ArrayNode list(AdminRequest request) {
        JsonNode response = api.get(request);
        if (!response.isArray()) {
            throw new KeycloakApiException(request + " did not return a JSON array");
        }
        for (JsonNode item : response) {
            if (!item.isObject()) {
                throw new KeycloakApiException(request + " returned an array that does not contain only objects");
            }
        }
        return (ArrayNode) response;
    }

    private ObjectNode object(AdminRequest request) {
        JsonNode response = api.get(request);
        if (!response.isObject()) {
            throw new KeycloakApiException(request + " did not return a JSON object");
        }
        return (ObjectNode) response;
    }

    private <T extends JsonNode> T required(String what, String role, Supplier<T> read) {
        try {
            return read.get();
        } catch (KeycloakAccessDeniedException e) {
            throw new KeycloakApiException("cannot read the " + what + ": " + e.getMessage()
                    + ". The reader client needs " + roleText.apply(role) + " (see " + guide + ")", e);
        }
    }

    private static void optional(ObjectNode document, Set<String> notVisible, String section, Supplier<ArrayNode> read) {
        try {
            document.set(section, read.get());
        } catch (KeycloakAccessDeniedException e) {
            notVisible.add(section);
        }
    }
}
