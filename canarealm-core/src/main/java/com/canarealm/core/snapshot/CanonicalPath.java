// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

public final class CanonicalPath {

    private CanonicalPath() {
    }

    public static String pointer(List<String> segments) {
        StringBuilder pointer = new StringBuilder();
        for (String segment : segments) {
            pointer.append('/').append(segment.replace("~", "~0").replace("/", "~1"));
        }
        return pointer.toString();
    }

    public static List<String> segments(String pointer) {
        if (pointer.isEmpty()) {
            return List.of();
        }
        if (pointer.charAt(0) != '/') {
            throw new IllegalArgumentException("a JSON pointer must start with '/': " + pointer);
        }
        List<String> segments = new ArrayList<>();
        for (String part : pointer.substring(1).split("/", -1)) {
            segments.add(part.replace("~1", "/").replace("~0", "~"));
        }
        return List.copyOf(segments);
    }

    public static JsonNode at(JsonNode root, List<String> segments) {
        JsonNode node = root;
        for (String segment : segments) {
            if (node == null || node.isMissingNode()) {
                return MissingNode.getInstance();
            }
            if (node.isArray()) {
                node = isIndex(segment) ? node.path(Integer.parseInt(segment)) : MissingNode.getInstance();
            } else {
                node = node.path(segment);
            }
        }
        return node == null ? MissingNode.getInstance() : node;
    }

    public static boolean startsWith(List<String> path, List<String> prefix) {
        return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
    }

    public static boolean isIndex(String segment) {
        if (segment.isEmpty() || segment.length() > 9) {
            return false;
        }
        for (int i = 0; i < segment.length(); i++) {
            if (!Character.isDigit(segment.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
