// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import tools.jackson.databind.JsonNode;

public record CanonicalSnapshot(String json, String hash) {

    public CanonicalSnapshot {
        if (json == null || json.isEmpty()) {
            throw new IllegalArgumentException("json must not be empty");
        }
        if (hash == null || !hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("hash must be 64 lower-case hex characters");
        }
    }

    public static CanonicalSnapshot of(JsonNode canonical) {
        String json = CanonicalJson.write(canonical);
        return new CanonicalSnapshot(json, CanonicalJson.sha256Hex(json));
    }

    @Override
    public String toString() {
        return "CanonicalSnapshot[hash=" + hash + ", length=" + json.length() + "]";
    }
}
