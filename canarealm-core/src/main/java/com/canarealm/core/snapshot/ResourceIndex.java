// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ResourceIndex {

    private static final ResourceIndex EMPTY = new ResourceIndex(Map.of());

    private final Map<String, List<String>> paths;

    public ResourceIndex(Map<String, List<String>> paths) {
        Map<String, List<String>> copy = new HashMap<>();
        paths.forEach((id, path) -> copy.put(id, List.copyOf(path)));
        this.paths = Collections.unmodifiableMap(copy);
    }

    public static ResourceIndex empty() {
        return EMPTY;
    }

    public Map<String, List<String>> paths() {
        return paths;
    }

    public Optional<List<String>> path(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(paths.get(id));
    }

    public Optional<String> realmId() {
        for (Map.Entry<String, List<String>> entry : paths.entrySet()) {
            if (entry.getValue().equals(List.of(RealmDocument.REALM))) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    public Optional<String> name(String id, String section) {
        return path(id).filter(path -> path.size() == 2 && path.getFirst().equals(section)).map(path -> path.get(1));
    }

    public ResourceIndex withFallback(ResourceIndex older) {
        Map<String, List<String>> merged = new HashMap<>(older.paths);
        merged.putAll(paths);
        return new ResourceIndex(merged);
    }

    public int size() {
        return paths.size();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ResourceIndex index && index.paths.equals(paths);
    }

    @Override
    public int hashCode() {
        return paths.hashCode();
    }

    @Override
    public String toString() {
        return "ResourceIndex[" + paths.size() + " resources]";
    }
}
