// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import com.canarealm.core.snapshot.CanonicalJson;
import java.time.Instant;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class ShopRealm {

    public static final String REALM_ID = "realm-uuid";
    public static final String ROLES_SCOPE_ID = "roles-uuid";
    public static final String MASTER_CLIENT_ID = "master-admin-cli-uuid";
    public static final String MASTER_USER_ID = "master-admin-user-uuid";
    public static final String ADMIN_IP = "192.0.2.10";

    private static final String RAW = """
            {"realm": {"id": "realm-uuid", "realm": "shop", "accessTokenLifespan": 300, "adminEventsEnabled": true,
                       "defaultRole": {"id": "dr", "name": "default-roles-shop", "composite": true}},
             "clients": [{"id": "web-uuid", "clientId": "shop-web", "redirectUris": ["https://shop.example.com/cb"],
                          "defaultClientScopes": ["basic", "roles"], "optionalClientScopes": [], "scopeMappings": {},
                          "protocolMappers": [], "roles": []}],
             "clientScopes": [{"id": "roles-uuid", "name": "roles", "protocol": "openid-connect",
                               "protocolMappers": [{"id": "m-realm", "name": "realm roles", "protocol": "openid-connect",
                                                    "protocolMapper": "oidc-usermodel-realm-role-mapper",
                                                    "config": {"claim.name": "realm_access.roles", "multivalued": "true"}}],
                               "scopeMappings": {}},
                              {"id": "basic-uuid", "name": "basic", "protocol": "openid-connect", "protocolMappers": [],
                               "scopeMappings": {}}],
             "defaultClientScopes": [{"id": "roles-uuid", "name": "roles"}, {"id": "basic-uuid", "name": "basic"}],
             "optionalClientScopes": [],
             "roles": [{"id": "r-customer", "name": "customer", "composite": false, "clientRole": false},
                       {"id": "dr", "name": "default-roles-shop", "composite": true, "clientRole": false,
                        "composites": [{"id": "r-customer", "name": "customer", "clientRole": false}]}],
             "notVisible": ["groups"]}
            """;

    private ShopRealm() {
    }

    public static ObjectNode pristine() {
        return (ObjectNode) CanonicalJson.parse(RAW);
    }

    public static ObjectNode broken() {
        ObjectNode realm = pristine();
        ((ArrayNode) realm.path("roles")).addObject().put("id", "r-sales").put("name", "SALES_MANAGER")
                .put("composite", false).put("clientRole", false);
        ((ObjectNode) realm.at("/clientScopes/0/scopeMappings")).putArray("realmMappings").addObject()
                .put("id", "r-sales").put("name", "SALES_MANAGER");
        return realm;
    }

    public static ObjectNode withAdminEventsOff(ObjectNode realm) {
        ((ObjectNode) realm.path("realm")).put("adminEventsEnabled", false);
        return realm;
    }

    public static ObjectNode event(String id, Instant time, String operation, String type, String path) {
        ObjectNode event = JsonNodeFactory.instance.objectNode();
        event.put("id", id);
        event.put("time", time.toEpochMilli());
        event.put("realmId", REALM_ID);
        event.put("operationType", operation);
        event.put("resourceType", type);
        event.put("resourcePath", path);
        event.put("representation", "[{\"id\":\"r-sales\",\"name\":\"SALES_MANAGER\"}]");
        event.putObject("authDetails").put("realmId", "master-uuid").put("clientId", MASTER_CLIENT_ID)
                .put("userId", MASTER_USER_ID).put("ipAddress", ADMIN_IP);
        return event;
    }

    public static ArrayNode breakEvents(Instant time) {
        ArrayNode events = JsonNodeFactory.instance.arrayNode();
        events.add(event("e-mapping", time.plusMillis(120), "CREATE", "REALM_SCOPE_MAPPING",
                "client-scopes/" + ROLES_SCOPE_ID + "/scope-mappings/realm"));
        events.add(event("e-role", time, "CREATE", "REALM_ROLE", "roles/SALES_MANAGER"));
        return events;
    }

    public static ArrayNode fixEvents(Instant time) {
        ArrayNode events = JsonNodeFactory.instance.arrayNode();
        events.add(event("f-role", time.plusMillis(110), "DELETE", "REALM_ROLE", "roles/SALES_MANAGER"));
        events.add(event("f-mapping", time, "DELETE", "REALM_SCOPE_MAPPING",
                "client-scopes/" + ROLES_SCOPE_ID + "/scope-mappings/realm"));
        return events;
    }
}
