// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

final class FakeAdminApi implements KeycloakAdminApi {

    private final Map<String, JsonNode> responses = new HashMap<>();
    private final Set<String> denied = new HashSet<>();
    private final List<String> requests = new ArrayList<>();

    FakeAdminApi answer(String request, JsonNode body) {
        responses.put(request, body);
        return this;
    }

    FakeAdminApi answer(String request, String body) {
        return answer(request, Json.json(body));
    }

    FakeAdminApi pages(String request, int pageSize, String items) {
        ArrayNode all = Json.array(items);
        String separator = request.contains("?") ? "&" : "?";
        for (int first = 0; first <= all.size(); first += pageSize) {
            ArrayNode page = all.arrayNode();
            for (int i = first; i < Math.min(first + pageSize, all.size()); i++) {
                page.add(all.get(i));
            }
            answer(request + separator + "first=" + first + "&max=" + pageSize, page);
        }
        return this;
    }

    FakeAdminApi deny(String relativePath) {
        denied.add(relativePath);
        return this;
    }

    FakeAdminApi allow(String relativePath) {
        denied.remove(relativePath);
        return this;
    }

    List<String> requests() {
        return requests;
    }

    @Override
    public JsonNode get(AdminRequest request) {
        requests.add(request.toString());
        if (denied.contains(request.relativePath())) {
            throw new KeycloakAccessDeniedException(request);
        }
        JsonNode body = responses.get(request.toString());
        if (body == null) {
            throw new AssertionError("unexpected request " + request);
        }
        return body.deepCopy();
    }
}
