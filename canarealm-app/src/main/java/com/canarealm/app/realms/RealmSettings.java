// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import java.util.ArrayList;
import java.util.List;

public record RealmSettings(String primary, List<String> listed, List<String> duplicates, boolean allRealms,
        List<String> exclude, int maxRealms) {

    public static final int DEFAULT_MAX_REALMS = 50;
    public static final int MAX_REALMS_LIMIT = 500;

    public RealmSettings {
        listed = List.copyOf(listed);
        duplicates = List.copyOf(duplicates);
        exclude = List.copyOf(exclude);
    }

    public static RealmSettings of(String realm, List<String> realms, boolean allRealms, List<String> exclude,
            int maxRealms) {
        List<String> names = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        String first = realm == null ? "" : realm;
        if (!first.isBlank()) {
            names.add(name(first, "canarealm.keycloak.realm"));
        }
        List<String> more = realms == null ? List.of() : realms;
        for (int i = 0; i < more.size(); i++) {
            String value = more.get(i) == null ? "" : more.get(i);
            if (value.isBlank()) {
                if (more.size() == 1) {
                    continue;
                }
                throw new IllegalArgumentException("canarealm.keycloak.realms[" + i + "] must not be blank");
            }
            String checked = name(value, "canarealm.keycloak.realms[" + i + "]");
            if (names.contains(checked)) {
                duplicates.add(checked);
            } else {
                names.add(checked);
            }
        }
        if (names.isEmpty()) {
            throw new IllegalArgumentException("no realm to watch: set canarealm.keycloak.realm (CANAREALM_KEYCLOAK_REALM)"
                    + " to the name of the realm, for example shop");
        }
        if (maxRealms < 1 || maxRealms > MAX_REALMS_LIMIT) {
            throw new IllegalArgumentException("canarealm.keycloak.max-realms must be from 1 to " + MAX_REALMS_LIMIT
                    + ", but was " + maxRealms);
        }
        List<String> patterns = new ArrayList<>();
        for (String pattern : exclude == null ? List.<String>of() : exclude) {
            String value = pattern == null ? "" : pattern.strip();
            if (!value.isEmpty() && !patterns.contains(value)) {
                patterns.add(value);
            }
        }
        return new RealmSettings(names.getFirst(), names, duplicates, allRealms, patterns, maxRealms);
    }

    public boolean several() {
        return listed.size() > 1 || allRealms;
    }

    public List<String> more() {
        return listed.subList(1, listed.size());
    }

    public boolean listedByName(String realm) {
        return listed.contains(realm);
    }

    private static String name(String value, String setting) {
        if (!value.strip().equals(value)) {
            throw new IllegalArgumentException(setting + " must not start or end with whitespace: '" + value + "'");
        }
        return value;
    }
}
