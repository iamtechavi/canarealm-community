// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.snapshot.RealmCollector;

public record RealmWatch(String name, KeycloakTarget target, KeycloakAdminApi api, RealmCollector collector,
        CheckRunner runner) {
}
