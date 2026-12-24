// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import static com.canarealm.core.snapshot.RealmDocument.CONFIG;
import static com.canarealm.core.snapshot.RealmDocument.PROTOCOL_MAPPERS;

import com.canarealm.core.snapshot.CanonicalPath;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class KeycloakDefaults {

    public static final String ACCESS_TOKEN = "access.token.claim";
    public static final String INTROSPECTION = "introspection.token.claim";
    public static final String ID_TOKEN = "id.token.claim";
    public static final String USERINFO = "userinfo.token.claim";
    public static final String LIGHTWEIGHT = "lightweight.claim";
    public static final String TOKEN_RESPONSE = "access.tokenResponse.claim";

    private static final Set<String> TOKEN_FLAGS = Set.of(ACCESS_TOKEN, INTROSPECTION, ID_TOKEN, USERINFO, LIGHTWEIGHT,
            TOKEN_RESPONSE);

    private static final Set<String> ACCESS_BY_DEFAULT = Set.of("oidc-audience-resolve-mapper", "oidc-allowed-origins-mapper");

    private static final Map<String, String> REALM_ATTRIBUTE_DEFAULTS = Map.of(
            "clientOfflineSessionIdleTimeout", "0",
            "clientOfflineSessionMaxLifespan", "0",
            "clientSessionIdleTimeout", "0",
            "clientSessionMaxLifespan", "0",
            "scimApiEnabled", "false");

    private KeycloakDefaults() {
    }

    public static boolean isTokenFlag(String key) {
        return TOKEN_FLAGS.contains(key);
    }

    public static boolean effectiveFlag(String key, JsonNode mapper) {
        JsonNode config = mapper.path(CONFIG);
        JsonNode value = config.path(key);
        if (value.isString()) {
            return value.stringValue().equals("true");
        }
        String type = mapper.path("protocolMapper").asString("");
        return switch (key) {
            case ACCESS_TOKEN -> ACCESS_BY_DEFAULT.contains(type);
            case INTROSPECTION -> ACCESS_BY_DEFAULT.contains(type) || effectiveFlag(ACCESS_TOKEN, mapper);
            case USERINFO -> effectiveFlag(ID_TOKEN, mapper);
            default -> false;
        };
    }

    public static boolean isDefaultRealmAttribute(String key, JsonNode value) {
        String defaultValue = REALM_ATTRIBUTE_DEFAULTS.get(key);
        return defaultValue != null && value != null && value.isString() && value.stringValue().equals(defaultValue);
    }

    public static boolean isNoise(Difference difference, JsonNode previous, JsonNode current) {
        if (difference.element()) {
            return false;
        }
        List<String> path = difference.path();
        int size = path.size();
        if (size == 6 && path.get(2).equals(PROTOCOL_MAPPERS) && path.get(4).equals(CONFIG) && isTokenFlag(path.get(5))) {
            List<String> mapper = path.subList(0, 4);
            JsonNode before = CanonicalPath.at(previous, mapper);
            JsonNode after = CanonicalPath.at(current, mapper);
            return before.isObject() && after.isObject()
                    && effectiveFlag(path.get(5), before) == effectiveFlag(path.get(5), after);
        }
        if (difference.kind() != DifferenceKind.CHANGED && size == 3 && path.get(0).equals("realm")
                && path.get(1).equals("attributes")) {
            return isDefaultRealmAttribute(path.get(2), difference.value());
        }
        return false;
    }

    public static JsonNode effectiveMapper(JsonNode mapper) {
        if (!(mapper instanceof ObjectNode object)) {
            return mapper;
        }
        ObjectNode copy = object.deepCopy();
        copy.remove("name");
        ObjectNode config = copy.get(CONFIG) instanceof ObjectNode existing ? existing : copy.putObject(CONFIG);
        for (String flag : TOKEN_FLAGS) {
            config.put(flag, String.valueOf(effectiveFlag(flag, object)));
        }
        return copy;
    }

    public static boolean sameMapper(JsonNode first, JsonNode second) {
        return effectiveMapper(first).equals(effectiveMapper(second));
    }
}
