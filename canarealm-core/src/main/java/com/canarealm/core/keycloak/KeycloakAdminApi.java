// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

import tools.jackson.databind.JsonNode;

@FunctionalInterface
public interface KeycloakAdminApi {

    JsonNode get(AdminRequest request);
}
