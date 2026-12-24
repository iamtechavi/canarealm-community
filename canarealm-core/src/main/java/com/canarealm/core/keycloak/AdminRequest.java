// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public record AdminRequest(List<String> path, Map<String, String> query) {

    public AdminRequest {
        path = List.copyOf(path);
        for (String segment : path) {
            if (segment.isBlank()) {
                throw new IllegalArgumentException("admin API path segments must not be blank");
            }
            if (segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("admin API path segments must not be '.' or '..'");
            }
        }
        query = Collections.unmodifiableMap(new LinkedHashMap<>(query));
    }

    public static AdminRequest of(String... segments) {
        return new AdminRequest(List.of(segments), Map.of());
    }

    public AdminRequest with(String name, Object value) {
        Map<String, String> next = new LinkedHashMap<>(query);
        next.put(name, String.valueOf(value));
        return new AdminRequest(path, next);
    }

    public String relativePath() {
        return path.stream().map(segment -> "/" + encode(segment)).collect(Collectors.joining());
    }

    public String queryString() {
        return query.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    public URI resolve(URI adminRealmUri) {
        String query = queryString();
        return URI.create(adminRealmUri + relativePath() + (query.isEmpty() ? "" : "?" + query));
    }

    @Override
    public String toString() {
        String query = queryString();
        String target = path.isEmpty() ? "/" : relativePath();
        return "GET " + target + (query.isEmpty() ? "" : "?" + query);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
