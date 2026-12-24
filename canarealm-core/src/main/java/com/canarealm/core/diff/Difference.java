// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import com.canarealm.core.snapshot.CanonicalPath;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record Difference(List<String> path, DifferenceKind kind, DifferenceCategory category, JsonNode before,
        JsonNode after, boolean element) {

    public Difference {
        path = List.copyOf(path);
        if (element && kind == DifferenceKind.CHANGED) {
            throw new IllegalArgumentException("a set element can only be added or removed");
        }
    }

    public String pointer() {
        return CanonicalPath.pointer(path);
    }

    public JsonNode value() {
        return kind == DifferenceKind.REMOVED ? before : after;
    }

    public String elementText() {
        JsonNode value = value();
        return element && value != null && value.isString() ? value.stringValue() : null;
    }
}
