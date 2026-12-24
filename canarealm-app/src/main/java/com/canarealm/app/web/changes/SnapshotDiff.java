// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.changes;

import com.canarealm.core.snapshot.CanonicalJson;
import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.AbstractDelta;
import com.github.difflib.patch.Patch;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

public final class SnapshotDiff {

    public static final int CONTEXT = 3;
    public static final int MAX_CHANGED_LINES = 400;
    public static final String PATH_SEPARATOR = " › ";

    public enum Kind {
        CONTEXT,
        REMOVED,
        ADDED,
        EMPTY
    }

    public record Cell(Integer number, String text, Kind kind) {

        static final Cell EMPTY = new Cell(null, "", Kind.EMPTY);
    }

    public record Row(Cell left, Cell right) {
    }

    public record Line(Integer oldNumber, Integer newNumber, Kind kind, String text) {
    }

    public record Hunk(String heading, List<Row> rows, List<Line> lines) {
    }

    public record Result(List<Hunk> hunks, int changedLines, int shownChangedLines) {

        public boolean truncated() {
            return shownChangedLines < changedLines;
        }

        public boolean empty() {
            return hunks.isEmpty();
        }
    }

    record JsonLine(String text, String path) {
    }

    private final List<JsonLine> before;
    private final List<JsonLine> after;
    private final Patch<String> patch;

    private SnapshotDiff(List<JsonLine> before, List<JsonLine> after) {
        this.before = before;
        this.after = after;
        this.patch = DiffUtils.diff(texts(before), texts(after));
    }

    public static SnapshotDiff of(String beforeJson, String afterJson) {
        return new SnapshotDiff(pretty(CanonicalJson.parse(beforeJson)), pretty(CanonicalJson.parse(afterJson)));
    }

    public Result result() {
        return result(MAX_CHANGED_LINES);
    }

    public Result result(int maxChangedLines) {
        List<AbstractDelta<String>> deltas = patch.getDeltas();
        int total = deltas.stream().mapToInt(delta -> delta.getSource().size() + delta.getTarget().size()).sum();
        List<Hunk> hunks = new ArrayList<>();
        int shown = 0;
        int index = 0;
        while (index < deltas.size() && shown < maxChangedLines) {
            int last = index;
            while (last + 1 < deltas.size() && deltas.get(last + 1).getSource().getPosition()
                    - end(deltas.get(last)) <= 2 * CONTEXT) {
                last++;
            }
            List<Row> rows = new ArrayList<>();
            List<Line> lines = new ArrayList<>();
            AbstractDelta<String> first = deltas.get(index);
            int source = Math.max(0, first.getSource().getPosition() - CONTEXT);
            int target = source + first.getTarget().getPosition() - first.getSource().getPosition();
            String heading = null;
            boolean cut = false;
            for (int d = index; d <= last && !cut; d++) {
                AbstractDelta<String> delta = deltas.get(d);
                while (source < delta.getSource().getPosition()) {
                    context(rows, lines, source++, target++);
                }
                int removed = delta.getSource().size();
                int added = delta.getTarget().size();
                if (heading == null) {
                    heading = removed > 0 ? before.get(source).path() : after.get(target).path();
                }
                int budget = maxChangedLines - shown;
                int shownRemoved = Math.min(removed, budget);
                int shownAdded = Math.min(added, Math.max(0, budget - shownRemoved));
                for (int i = 0; i < Math.max(shownRemoved, shownAdded); i++) {
                    Cell left = i < shownRemoved ? new Cell(source + i + 1, before.get(source + i).text(), Kind.REMOVED)
                            : Cell.EMPTY;
                    Cell right = i < shownAdded ? new Cell(target + i + 1, after.get(target + i).text(), Kind.ADDED)
                            : Cell.EMPTY;
                    rows.add(new Row(left, right));
                }
                for (int i = 0; i < shownRemoved; i++) {
                    lines.add(new Line(source + i + 1, null, Kind.REMOVED, before.get(source + i).text()));
                }
                for (int i = 0; i < shownAdded; i++) {
                    lines.add(new Line(null, target + i + 1, Kind.ADDED, after.get(target + i).text()));
                }
                shown += shownRemoved + shownAdded;
                source += removed;
                target += added;
                cut = shownRemoved < removed || shownAdded < added || (shown >= maxChangedLines && d < last);
            }
            if (!cut) {
                int stop = Math.min(before.size(), end(deltas.get(last)) + CONTEXT);
                while (source < stop && target < after.size()) {
                    context(rows, lines, source++, target++);
                }
            }
            hunks.add(new Hunk(heading == null ? "" : heading, List.copyOf(rows), List.copyOf(lines)));
            index = last + 1;
        }
        return new Result(List.copyOf(hunks), total, Math.min(shown, total));
    }

    public String unified(String beforeName, String afterName) {
        List<String> lines = UnifiedDiffUtils.generateUnifiedDiff(beforeName, afterName, texts(before), patch, CONTEXT);
        return lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
    }

    private void context(List<Row> rows, List<Line> lines, int source, int target) {
        String text = before.get(source).text();
        rows.add(new Row(new Cell(source + 1, text, Kind.CONTEXT), new Cell(target + 1, after.get(target).text(),
                Kind.CONTEXT)));
        lines.add(new Line(source + 1, target + 1, Kind.CONTEXT, text));
    }

    private static int end(AbstractDelta<String> delta) {
        return delta.getSource().getPosition() + delta.getSource().size();
    }

    private static List<String> texts(List<JsonLine> lines) {
        return lines.stream().map(JsonLine::text).toList();
    }

    static List<JsonLine> pretty(JsonNode root) {
        List<JsonLine> lines = new ArrayList<>();
        write(root, null, List.of(), 0, true, lines);
        return lines;
    }

    private static void write(JsonNode node, String key, List<String> context, int depth, boolean last,
            List<JsonLine> out) {
        String indent = "  ".repeat(depth);
        String prefix = indent + (key == null ? "" : quote(key) + ": ");
        String comma = last ? "" : ",";
        List<String> own = new ArrayList<>(context);
        if (key != null) {
            own.add(key);
        }
        String path = String.join(PATH_SEPARATOR, own);
        if (node.isObject() && !node.isEmpty()) {
            out.add(new JsonLine(prefix + "{", path));
            List<Map.Entry<String, JsonNode>> entries = new ArrayList<>(node.properties());
            for (int i = 0; i < entries.size(); i++) {
                write(entries.get(i).getValue(), entries.get(i).getKey(), own, depth + 1, i == entries.size() - 1, out);
            }
            out.add(new JsonLine(indent + "}" + comma, path));
        } else if (node.isArray() && !node.isEmpty()) {
            out.add(new JsonLine(prefix + "[", path));
            for (int i = 0; i < node.size(); i++) {
                write(node.get(i), null, own, depth + 1, i == node.size() - 1, out);
            }
            out.add(new JsonLine(indent + "]" + comma, path));
        } else if (node.isObject()) {
            out.add(new JsonLine(prefix + "{}" + comma, path));
        } else if (node.isArray()) {
            out.add(new JsonLine(prefix + "[]" + comma, path));
        } else {
            out.add(new JsonLine(prefix + CanonicalJson.write(node) + comma, path));
        }
    }

    private static String quote(String key) {
        return CanonicalJson.write(JsonNodeFactory.instance.stringNode(key));
    }
}
