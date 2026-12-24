// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import java.util.List;
import tools.jackson.databind.JsonNode;

public record Diff(JsonNode previousFormat, JsonNode currentFormat, List<Difference> differences) {

    public Diff {
        differences = List.copyOf(differences);
    }

    public boolean formatChanged() {
        return !previousFormat.equals(currentFormat);
    }

    public boolean isEmpty() {
        return differences.isEmpty();
    }

    public List<Difference> realmDifferences() {
        return differences.stream().filter(difference -> difference.category() == DifferenceCategory.REALM).toList();
    }
}
