// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.COMPONENTS;
import static com.canarealm.core.snapshot.RealmDocument.COMPOSITES;
import static com.canarealm.core.snapshot.RealmDocument.CONFIG;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.IDENTITY_PROVIDERS;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_CLIENT_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.MAPPED_REALM_ROLES;
import static com.canarealm.core.snapshot.RealmDocument.NOT_VISIBLE;
import static com.canarealm.core.snapshot.RealmDocument.OPTIONAL_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.REALM;
import static com.canarealm.core.snapshot.RealmDocument.REALM_DEFAULT_CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.ROLES;
import static com.canarealm.core.snapshot.RealmDocument.SCOPE_MAPPINGS;

import java.util.ArrayList;
import java.util.List;

public final class CanonicalLayout {

    public static final String ANY = "*";

    public static final List<String> REALM_SET_FIELDS =
            List.of("eventsListeners", "enabledEventTypes", "supportedLocales", "requiredCredentials", "defaultGroups");

    public static final List<String> CLIENT_SET_FIELDS =
            List.of("redirectUris", "webOrigins", "defaultClientScopes", "optionalClientScopes");

    public static final List<String> GROUP_SET_FIELDS = List.of("realmRoles");

    public static final List<String> IDENTITY_PROVIDER_SET_FIELDS = List.of("types");

    private static final List<List<String>> SET_PATHS = buildSetPaths();

    private CanonicalLayout() {
    }

    public static boolean isSet(List<String> path) {
        for (List<String> pattern : SET_PATHS) {
            if (matches(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matches(List<String> pattern, List<String> path) {
        if (pattern.size() != path.size()) {
            return false;
        }
        for (int i = 0; i < pattern.size(); i++) {
            if (!pattern.get(i).equals(ANY) && !pattern.get(i).equals(path.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<List<String>> buildSetPaths() {
        List<List<String>> paths = new ArrayList<>();
        REALM_SET_FIELDS.forEach(field -> paths.add(List.of(REALM, field)));
        CLIENT_SET_FIELDS.forEach(field -> paths.add(List.of(CLIENTS, ANY, field)));
        paths.add(List.of(CLIENTS, ANY, RealmNormalizer.REGISTERED_NODES));
        for (String owner : List.of(CLIENTS, CLIENT_SCOPES)) {
            paths.add(List.of(owner, ANY, SCOPE_MAPPINGS, MAPPED_REALM_ROLES));
            paths.add(List.of(owner, ANY, SCOPE_MAPPINGS, MAPPED_CLIENT_ROLES, ANY));
        }
        paths.add(List.of(ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES));
        paths.add(List.of(ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, ANY));
        paths.add(List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_REALM_ROLES));
        paths.add(List.of(CLIENTS, ANY, ROLES, ANY, COMPOSITES, MAPPED_CLIENT_ROLES, ANY));
        paths.add(List.of(REALM_DEFAULT_CLIENT_SCOPES, DEFAULT_SCOPES));
        paths.add(List.of(REALM_DEFAULT_CLIENT_SCOPES, OPTIONAL_SCOPES));
        GROUP_SET_FIELDS.forEach(field -> paths.add(List.of(GROUPS, ANY, field)));
        paths.add(List.of(GROUPS, ANY, CLIENT_ROLES, ANY));
        paths.add(List.of(DEFAULT_GROUPS));
        IDENTITY_PROVIDER_SET_FIELDS.forEach(field -> paths.add(List.of(IDENTITY_PROVIDERS, ANY, field)));
        paths.add(List.of(COMPONENTS, ANY, ANY, CONFIG, ANY));
        paths.add(List.of(NOT_VISIBLE));
        return List.copyOf(paths);
    }
}
