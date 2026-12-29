// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

public record ScopedRealm(String name, String serverUrl, Long id, boolean watched, boolean multi, boolean primary) {

    public Optional<Long> realmId() {
        return Optional.ofNullable(id);
    }

    public boolean explicit() {
        return multi || !primary;
    }

    public String query() {
        return explicit() ? "realm=" + encode(name) : "";
    }

    public String link(String path) {
        if (!explicit()) {
            return path;
        }
        int hash = path.indexOf('#');
        String base = hash < 0 ? path : path.substring(0, hash);
        String fragment = hash < 0 ? "" : path.substring(hash);
        return base + (base.contains("?") ? "&" : "?") + query() + fragment;
    }

    public String with(String query) {
        String own = query();
        if (query == null || query.isEmpty()) {
            return own;
        }
        return own.isEmpty() ? query : query + "&" + own;
    }

    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
