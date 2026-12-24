// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import static com.canarealm.core.snapshot.RealmDocument.DEFAULT_GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.FORMAT;
import static com.canarealm.core.snapshot.RealmDocument.GROUPS;
import static com.canarealm.core.snapshot.RealmDocument.NOT_VISIBLE;

import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.StringNode;

public final class CanonicalDiff {

    private CanonicalDiff() {
    }

    public static Diff compare(JsonNode previous, JsonNode current) {
        JsonNode previousFormat = previous.path(FORMAT);
        JsonNode currentFormat = current.path(FORMAT);
        List<Difference> differences = new ArrayList<>();
        if (!previousFormat.equals(currentFormat)) {
            differences.add(new Difference(List.of(FORMAT), DifferenceKind.CHANGED, DifferenceCategory.FORMAT,
                    previousFormat, currentFormat, false));
            return new Diff(previousFormat, currentFormat, differences);
        }
        Set<String> hiddenBefore = texts(previous.path(NOT_VISIBLE));
        Set<String> hiddenAfter = texts(current.path(NOT_VISIBLE));
        Set<String> skipped = new TreeSet<>();
        for (String section : union(hiddenBefore, hiddenAfter)) {
            skipped.add(section);
            if (section.equals(GROUPS)) {
                skipped.add(DEFAULT_GROUPS);
            }
            if (!hiddenBefore.contains(section)) {
                differences.add(permission(DifferenceKind.ADDED, section));
            } else if (!hiddenAfter.contains(section)) {
                differences.add(permission(DifferenceKind.REMOVED, section));
            }
        }
        for (String key : union(previous.propertyNames(), current.propertyNames())) {
            if (!key.equals(FORMAT) && !key.equals(NOT_VISIBLE) && !skipped.contains(key)) {
                compare(List.of(key), previous.get(key), current.get(key), differences);
            }
        }
        return new Diff(previousFormat, currentFormat, differences);
    }

    private static Difference permission(DifferenceKind kind, String section) {
        JsonNode value = StringNode.valueOf(section);
        return new Difference(List.of(NOT_VISIBLE), kind, DifferenceCategory.PERMISSION,
                kind == DifferenceKind.REMOVED ? value : null, kind == DifferenceKind.ADDED ? value : null, true);
    }

    private static void compare(List<String> path, JsonNode before, JsonNode after, List<Difference> out) {
        boolean hasBefore = before != null && !before.isMissingNode();
        boolean hasAfter = after != null && !after.isMissingNode();
        if (CanonicalLayout.isSet(path) && (!hasBefore || before.isArray()) && (!hasAfter || after.isArray())) {
            compareSet(path, hasBefore ? before : null, hasAfter ? after : null, out);
            return;
        }
        if (!hasBefore && !hasAfter) {
            return;
        }
        if (!hasBefore) {
            out.add(new Difference(path, DifferenceKind.ADDED, DifferenceCategory.REALM, null, after, false));
            return;
        }
        if (!hasAfter) {
            out.add(new Difference(path, DifferenceKind.REMOVED, DifferenceCategory.REALM, before, null, false));
            return;
        }
        if (before.equals(after)) {
            return;
        }
        if (before.isObject() && after.isObject()) {
            for (String key : union(before.propertyNames(), after.propertyNames())) {
                compare(append(path, key), before.get(key), after.get(key), out);
            }
            return;
        }
        if (before.isArray() && after.isArray() && before.size() == after.size()) {
            for (int i = 0; i < before.size(); i++) {
                compare(append(path, String.valueOf(i)), before.get(i), after.get(i), out);
            }
            return;
        }
        out.add(new Difference(path, DifferenceKind.CHANGED, DifferenceCategory.REALM, before, after, false));
    }

    private static void compareSet(List<String> path, JsonNode before, JsonNode after, List<Difference> out) {
        Map<String, JsonNode> previous = elements(before);
        Map<String, JsonNode> current = elements(after);
        previous.forEach((key, value) -> {
            if (!current.containsKey(key)) {
                out.add(new Difference(path, DifferenceKind.REMOVED, DifferenceCategory.REALM, value, null, true));
            }
        });
        current.forEach((key, value) -> {
            if (!previous.containsKey(key)) {
                out.add(new Difference(path, DifferenceKind.ADDED, DifferenceCategory.REALM, null, value, true));
            }
        });
    }

    private static Map<String, JsonNode> elements(JsonNode array) {
        Map<String, JsonNode> elements = new TreeMap<>();
        if (array != null) {
            for (JsonNode element : array) {
                elements.put(CanonicalJson.write(element), element);
            }
        }
        return elements;
    }

    private static Set<String> texts(JsonNode array) {
        Set<String> texts = new TreeSet<>();
        for (JsonNode element : array) {
            texts.add(element.asString());
        }
        return texts;
    }

    private static Set<String> union(Iterable<String> first, Iterable<String> second) {
        Set<String> union = new TreeSet<>();
        first.forEach(union::add);
        second.forEach(union::add);
        return union;
    }

    private static List<String> append(List<String> path, String segment) {
        List<String> longer = new ArrayList<>(path.size() + 1);
        longer.addAll(path);
        longer.add(segment);
        return longer;
    }
}
