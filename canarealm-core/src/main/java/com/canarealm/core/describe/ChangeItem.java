// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.describe;

import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceCategory;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record ChangeItem(DifferenceCategory category, DifferenceKind kind, List<String> path, JsonNode before,
        JsonNode after, String sentence, List<Difference> differences) {

    public ChangeItem {
        path = List.copyOf(path);
        differences = List.copyOf(differences);
    }

    public String pointer() {
        return CanonicalPath.pointer(path);
    }

    public boolean contains(Difference difference) {
        return differences.contains(difference);
    }

    public boolean isElementItem() {
        return !differences.isEmpty() && differences.stream().allMatch(Difference::element)
                && differences.stream().allMatch(difference -> difference.path().equals(path));
    }

    public List<String> elements() {
        List<String> elements = new ArrayList<>();
        if (isElementItem()) {
            for (Difference difference : differences) {
                String text = difference.elementText();
                if (text != null) {
                    elements.add(text);
                }
            }
        }
        return elements;
    }
}
