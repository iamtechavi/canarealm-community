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
import static com.canarealm.core.snapshot.RealmDocument.FORMAT;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.IDENTITY_PROVIDERS;
import static com.canarealm.core.snapshot.RealmDocument.MAPPERS;
import static com.canarealm.core.snapshot.RealmDocument.NOT_VISIBLE;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REQUIRED_ACTIONS;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class RealmNormalizer {

    public static final int FORMAT_VERSION = 1;

    static final String POST_LOGOUT_REDIRECT_URIS = "post.logout.redirect.uris";

    static final String USER_STORAGE_PROVIDER = "org.keycloak.storage.UserStorageProvider";

    static final String REGISTERED_NODES = "registeredNodes";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final SecretMasker masker;

    public RealmNormalizer(SecretMasker masker) {
        this.masker = masker;
    }

    public ObjectNode normalize(JsonNode raw) {
        if (!(raw instanceof ObjectNode)) {
            throw new IllegalArgumentException("the realm document must be a JSON object");
        }
        ObjectNode source = (ObjectNode) raw.deepCopy();
        masker.mask(source);
        References references = new References(source);

        ObjectNode canonical = NODES.objectNode();
        canonical.put(FORMAT, FORMAT_VERSION);
        canonical.set(REALM, realm(source.path(REALM)));
        canonical.set(CLIENTS, keyBy(source.path(CLIENTS), field("clientId"), client -> client(client, references)));
        canonical.set(CLIENT_SCOPES, keyBy(source.path(CLIENT_SCOPES), field("name"), RealmNormalizer::clientScope));
        canonical.set(REALM_DEFAULT_CLIENT_SCOPES, realmDefaultClientScopes(source));
        canonical.set(ROLES, roles(source.path(ROLES), references));
        if (source.has(GROUPS)) {
            canonical.set(GROUPS, keyBy(source.path(GROUPS), field("path"), RealmNormalizer::group));
            canonical.set(DEFAULT_GROUPS, sortedSet(values(source.path(DEFAULT_GROUPS), "path")));
        }
        if (source.has(IDENTITY_PROVIDERS)) {
            canonical.set(IDENTITY_PROVIDERS,
                    keyBy(source.path(IDENTITY_PROVIDERS), field("alias"), RealmNormalizer::identityProvider));
        }
        if (source.has(AUTHENTICATION_FLOWS)) {
            canonical.set(AUTHENTICATION_FLOWS,
                    keyBy(source.path(AUTHENTICATION_FLOWS), field("alias"), RealmNormalizer::authenticationFlow));
        }
        if (source.has(REQUIRED_ACTIONS)) {
            canonical.set(REQUIRED_ACTIONS, keyBy(source.path(REQUIRED_ACTIONS), field("alias"), UnaryOperator.identity()));
        }
        if (source.has(COMPONENTS)) {
            canonical.set(COMPONENTS, components(source.path(COMPONENTS), references));
        }
        canonical.set(NOT_VISIBLE, sortedSet(source.path(NOT_VISIBLE)));
        return canonical;
    }

    public ResourceIndex index(JsonNode raw) {
        if (!(raw instanceof ObjectNode)) {
            throw new IllegalArgumentException("the realm document must be a JSON object");
        }
        ObjectNode source = (ObjectNode) raw.deepCopy();
        masker.mask(source);
        References references = new References(source);
        Map<String, List<String>> paths = new HashMap<>();
        put(paths, source.path(REALM).path("id"), List.of(REALM));
        for (JsonNode client : source.path(CLIENTS)) {
            List<String> path = List.of(CLIENTS, client.path("clientId").asString());
            put(paths, client.path("id"), path);
            indexMappers(paths, client, path);
            for (JsonNode role : client.path(ROLES)) {
                put(paths, role.path("id"), append(path, ROLES, role.path("name").asString()));
            }
        }
        for (JsonNode scope : source.path(CLIENT_SCOPES)) {
            List<String> path = List.of(CLIENT_SCOPES, scope.path("name").asString());
            put(paths, scope.path("id"), path);
            indexMappers(paths, scope, path);
        }
        for (JsonNode role : source.path(ROLES)) {
            put(paths, role.path("id"), List.of(ROLES, role.path("name").asString()));
        }
        for (JsonNode flow : source.path(AUTHENTICATION_FLOWS)) {
            List<String> path = List.of(AUTHENTICATION_FLOWS, flow.path("alias").asString());
            put(paths, flow.path("id"), path);
            int position = 0;
            for (JsonNode execution : flow.path(EXECUTIONS)) {
                List<String> executionPath = append(path, EXECUTIONS, String.valueOf(position++));
                put(paths, execution.path("id"), executionPath);
                put(paths, execution.path("authenticationConfig"), append(executionPath, EXECUTION_CONFIG));
            }
        }
        for (JsonNode component : source.path(COMPONENTS)) {
            put(paths, component.path("id"),
                    List.of(COMPONENTS, component.path("providerType").asString(), references.componentKey(component)));
        }
        for (JsonNode provider : source.path(IDENTITY_PROVIDERS)) {
            List<String> path = List.of(IDENTITY_PROVIDERS, provider.path("alias").asString());
            put(paths, provider.path("internalId"), path);
            for (JsonNode mapper : provider.path(MAPPERS)) {
                put(paths, mapper.path("id"), append(path, MAPPERS, mapper.path("name").asString()));
            }
        }
        return new ResourceIndex(paths);
    }

    private static void indexMappers(Map<String, List<String>> paths, JsonNode owner, List<String> ownerPath) {
        for (JsonNode mapper : owner.path("protocolMappers")) {
            put(paths, mapper.path("id"), append(ownerPath, "protocolMappers", mapper.path("name").asString()));
        }
    }

    private static void put(Map<String, List<String>> paths, JsonNode id, List<String> path) {
        String value = id.asString("");
        if (!value.isEmpty()) {
            paths.putIfAbsent(value, path);
        }
    }

    private static List<String> append(List<String> path, String... segments) {
        List<String> longer = new ArrayList<>(path);
        longer.addAll(Arrays.asList(segments));
        return List.copyOf(longer);
    }

    private static ObjectNode realm(JsonNode raw) {
        ObjectNode realm = raw.isObject() ? (ObjectNode) raw.deepCopy() : NODES.objectNode();
        realm.remove("id");
        if (realm.get("defaultRole") instanceof ObjectNode defaultRole) {
            defaultRole.remove(List.of("id", "containerId"));
        }
        sortSets(realm, CanonicalLayout.REALM_SET_FIELDS);
        return realm;
    }

    private static ObjectNode client(ObjectNode client, References references) {
        client.remove(List.of("id", "access"));
        sortSets(client, CanonicalLayout.CLIENT_SET_FIELDS);
        if (client.get("attributes") instanceof ObjectNode attributes
                && attributes.path(POST_LOGOUT_REDIRECT_URIS).isString()) {
            attributes.put(POST_LOGOUT_REDIRECT_URIS,
                    sortedJoinedList(attributes.path(POST_LOGOUT_REDIRECT_URIS).stringValue()));
        }
        if (client.get("authenticationFlowBindingOverrides") instanceof ObjectNode overrides) {
            for (String binding : List.copyOf(overrides.propertyNames())) {
                String flowId = overrides.path(binding).asString();
                overrides.put(binding, references.flowAliases.getOrDefault(flowId, flowId));
            }
        }
        if (client.get(REGISTERED_NODES) instanceof ObjectNode nodes) {
            client.set(REGISTERED_NODES, sortedSet(nodes.propertyNames().stream().<JsonNode>map(NODES::stringNode).toList()));
        }
        client.set("protocolMappers", protocolMappers(client.path("protocolMappers")));
        client.set(SCOPE_MAPPINGS, scopeMappings(client.path(SCOPE_MAPPINGS)));
        client.set(ROLES, roles(client.path(ROLES), references));
        return client;
    }

    private static ObjectNode clientScope(ObjectNode scope) {
        scope.remove("id");
        scope.set("protocolMappers", protocolMappers(scope.path("protocolMappers")));
        scope.set(SCOPE_MAPPINGS, scopeMappings(scope.path(SCOPE_MAPPINGS)));
        return scope;
    }

    private static ObjectNode realmDefaultClientScopes(JsonNode source) {
        ObjectNode scopes = NODES.objectNode();
        scopes.set("default", sortedSet(values(source.path(DEFAULT_CLIENT_SCOPES), "name")));
        scopes.set("optional", sortedSet(values(source.path(OPTIONAL_CLIENT_SCOPES), "name")));
        return scopes;
    }

    private static ObjectNode roles(JsonNode raw, References references) {
        return keyBy(raw, field("name"), role -> {
            role.remove(List.of("id", "containerId"));
            if (!role.has("attributes")) {
                role.set("attributes", NODES.objectNode());
            }
            if (role.has(COMPOSITES)) {
                role.set(COMPOSITES, composites(role.path(COMPOSITES), references));
            }
            return role;
        });
    }

    private static ObjectNode composites(JsonNode roles, References references) {
        List<JsonNode> realmRoles = new ArrayList<>();
        Map<String, List<JsonNode>> clientRoles = new TreeMap<>();
        for (JsonNode role : roles) {
            if (role.path("clientRole").asBoolean()) {
                String containerId = role.path("containerId").asString();
                String clientId = references.clientIds.getOrDefault(containerId, containerId);
                clientRoles.computeIfAbsent(clientId, ignored -> new ArrayList<>()).add(role.path("name"));
            } else {
                realmRoles.add(role.path("name"));
            }
        }
        ObjectNode composites = NODES.objectNode();
        composites.set("realm", sortedSet(realmRoles));
        ObjectNode client = composites.putObject("client");
        clientRoles.forEach((clientId, names) -> client.set(clientId, sortedSet(names)));
        return composites;
    }

    private static ObjectNode scopeMappings(JsonNode raw) {
        ObjectNode mappings = NODES.objectNode();
        mappings.set("realm", sortedSet(values(raw.path("realmMappings"), "name")));
        Map<String, JsonNode> clients = new TreeMap<>();
        for (Map.Entry<String, JsonNode> entry : raw.path("clientMappings").properties()) {
            String clientId = entry.getValue().path("client").asString(entry.getKey());
            clients.put(clientId, sortedSet(values(entry.getValue().path("mappings"), "name")));
        }
        ObjectNode client = mappings.putObject("client");
        clients.forEach(client::set);
        return mappings;
    }

    private static ObjectNode protocolMappers(JsonNode raw) {
        return keyBy(raw, field("name"), mapper -> {
            mapper.remove("id");
            return mapper;
        });
    }

    private static ObjectNode group(ObjectNode group) {
        group.remove(List.of("id", "parentId", "subGroups", "subGroupCount", "access"));
        sortSets(group, CanonicalLayout.GROUP_SET_FIELDS);
        if (group.get("clientRoles") instanceof ObjectNode clientRoles) {
            for (String clientId : List.copyOf(clientRoles.propertyNames())) {
                clientRoles.set(clientId, sortedSet(clientRoles.path(clientId)));
            }
        }
        return group;
    }

    private static ObjectNode identityProvider(ObjectNode provider) {
        provider.remove("internalId");
        sortSets(provider, CanonicalLayout.IDENTITY_PROVIDER_SET_FIELDS);
        provider.set(MAPPERS, keyBy(provider.path(MAPPERS), field("name"), mapper -> {
            mapper.remove(List.of("id", "identityProviderAlias"));
            return mapper;
        }));
        return provider;
    }

    private static ObjectNode authenticationFlow(ObjectNode flow) {
        flow.remove("id");
        if (flow.get("authenticationExecutions") instanceof ArrayNode executions) {
            List<JsonNode> ordered = new ArrayList<>();
            executions.forEach(ordered::add);
            ordered.sort(Comparator.comparingInt((JsonNode execution) -> execution.path("priority").asInt())
                    .thenComparing(CanonicalJson::write));
            flow.set("authenticationExecutions", NODES.arrayNode().addAll(ordered));
        }
        ArrayNode executions = NODES.arrayNode();
        for (JsonNode raw : flow.path(EXECUTIONS)) {
            ObjectNode execution = (ObjectNode) raw.deepCopy();
            execution.remove(List.of("id", "flowId", "authenticationConfig"));
            if (execution.get(EXECUTION_CONFIG) instanceof ObjectNode config) {
                config.remove("id");
            }
            executions.add(execution);
        }
        flow.set(EXECUTIONS, executions);
        return flow;
    }

    private static ObjectNode components(JsonNode raw, References references) {
        Map<String, List<JsonNode>> byType = new TreeMap<>();
        for (JsonNode component : raw) {
            byType.computeIfAbsent(component.path("providerType").asString(), ignored -> new ArrayList<>()).add(component);
        }
        ObjectNode components = NODES.objectNode();
        byType.forEach((type, items) -> components.set(type,
                keyBy(NODES.arrayNode().addAll(items), references::componentKey, component -> {
                    String parentId = component.path("parentId").asString();
                    component.remove(List.of("id", "parentId"));
                    if (references.components.containsKey(parentId)) {
                        component.put("parent", references.componentKey(references.components.get(parentId)));
                    }
                    if (component.get("config") instanceof ObjectNode config) {
                        for (String key : List.copyOf(config.propertyNames())) {
                            if (USER_STORAGE_PROVIDER.equals(type) && isLastSync(key)) {
                                config.remove(key);
                            } else if (config.path(key).isArray()) {
                                config.set(key, sortedSet(config.path(key)));
                            }
                        }
                    }
                    return component;
                })));
        return components;
    }

    private static boolean isLastSync(String key) {
        return key.equals("lastSync") || key.startsWith("lastSync_");
    }

    private static ObjectNode keyBy(JsonNode items, Function<JsonNode, String> key, UnaryOperator<ObjectNode> transform) {
        Map<String, List<ObjectNode>> grouped = new TreeMap<>();
        for (JsonNode item : items) {
            if (item instanceof ObjectNode object) {
                String name = key.apply(object);
                grouped.computeIfAbsent(name, ignored -> new ArrayList<>()).add(transform.apply(object.deepCopy()));
            }
        }
        ObjectNode keyed = NODES.objectNode();
        grouped.forEach((name, entries) -> {
            entries.sort(Comparator.comparing(CanonicalJson::write));
            for (int i = 0; i < entries.size(); i++) {
                keyed.set(i == 0 ? name : name + " #" + (i + 1), entries.get(i));
            }
        });
        return keyed;
    }

    private static Function<JsonNode, String> field(String name) {
        return node -> node.path(name).asString();
    }

    private static List<JsonNode> values(JsonNode items, String field) {
        List<JsonNode> values = new ArrayList<>();
        for (JsonNode item : items) {
            if (item.has(field)) {
                values.add(item.get(field));
            }
        }
        return values;
    }

    private static void sortSets(ObjectNode node, List<String> fields) {
        for (String field : fields) {
            if (node.path(field).isArray()) {
                node.set(field, sortedSet(node.path(field)));
            }
        }
    }

    private static ArrayNode sortedSet(Iterable<JsonNode> values) {
        Map<String, JsonNode> sorted = new TreeMap<>();
        for (JsonNode value : values) {
            sorted.put(CanonicalJson.write(value), value);
        }
        return NODES.arrayNode().addAll(sorted.values());
    }

    private static String sortedJoinedList(String joined) {
        return String.join("##", Arrays.stream(joined.split("##")).filter(part -> !part.isEmpty()).sorted().distinct()
                .toList());
    }

    private static final class References {

        private final Map<String, String> clientIds = new HashMap<>();
        private final Map<String, String> flowAliases = new HashMap<>();
        private final Map<String, JsonNode> components = new HashMap<>();

        private References(JsonNode source) {
            for (JsonNode client : source.path(CLIENTS)) {
                clientIds.put(client.path("id").asString(), client.path("clientId").asString());
            }
            for (JsonNode flow : source.path(AUTHENTICATION_FLOWS)) {
                flowAliases.put(flow.path("id").asString(), flow.path("alias").asString());
            }
            for (JsonNode component : source.path(COMPONENTS)) {
                components.put(component.path("id").asString(), component);
            }
        }

        private String componentKey(JsonNode component) {
            StringBuilder key = new StringBuilder();
            JsonNode parent = components.get(component.path("parentId").asString());
            if (parent != null && parent != component) {
                key.append(parent.path("name").asString()).append('/');
            }
            key.append(component.path("name").asString());
            String subType = component.path("subType").asString();
            if (!subType.isEmpty()) {
                key.append(" [").append(subType).append(']');
            }
            return key.toString();
        }
    }
}
