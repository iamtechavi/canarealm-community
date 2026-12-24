// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import com.canarealm.core.describe.Names;
import com.canarealm.core.snapshot.CanonicalJson;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public record ChatSummary(String label, String realm, String title, String detailsTitle, List<String> details,
        String why, String cause, String who, String fix, String note, String ruleId, long problemId, Instant time) {

    public static final int MAX_DETAILS = 5;

    public static final int MAX_LINE = 300;

    public ChatSummary {
        label = text(label, 16);
        realm = text(realm, 255);
        title = text(title, 500);
        detailsTitle = text(detailsTitle, 64);
        details = details(details);
        why = optional(why, 600);
        cause = optional(cause, 600);
        who = optional(who, MAX_LINE);
        fix = optional(fix, 800);
        note = optional(note, 600);
        ruleId = text(ruleId, 64);
    }

    public ChatSummary forProblem(long id) {
        return new ChatSummary(label, realm, title, detailsTitle, details, why, cause, who, fix, note, ruleId, id, time);
    }

    public String toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("label", label);
        node.put("realm", realm);
        node.put("title", title);
        node.put("detailsTitle", detailsTitle);
        ArrayNode lines = node.putArray("details");
        details.forEach(lines::add);
        put(node, "why", why);
        put(node, "cause", cause);
        put(node, "who", who);
        put(node, "fix", fix);
        put(node, "note", note);
        node.put("ruleId", ruleId);
        node.put("problemId", problemId);
        if (time != null) {
            node.put("time", time.toString());
        }
        return CanonicalJson.write(node);
    }

    public static ChatSummary fromJson(String json) {
        JsonNode node = CanonicalJson.parse(json);
        List<String> details = new ArrayList<>();
        node.path("details").forEach(line -> details.add(line.asString()));
        String time = value(node, "time");
        return new ChatSummary(node.path("label").asString(), node.path("realm").asString(), node.path("title").asString(),
                node.path("detailsTitle").asString(), details, value(node, "why"), value(node, "cause"),
                value(node, "who"), value(node, "fix"), value(node, "note"), node.path("ruleId").asString(),
                node.path("problemId").asLong(0), time == null ? null : Instant.parse(time));
    }

    public static String shorten(String text, int max) {
        if (text == null) {
            return null;
        }
        String line = Names.oneLine(text).strip();
        if (line.length() <= max) {
            return line;
        }
        int end = line.lastIndexOf(". ", max - 1);
        if (end >= max / 3) {
            return line.substring(0, end + 1);
        }
        return Names.truncate(line, max);
    }

    private static List<String> details(List<String> lines) {
        if (lines == null) {
            return List.of();
        }
        List<String> kept = new ArrayList<>(lines.stream().limit(lines.size() > MAX_DETAILS ? MAX_DETAILS - 1 : MAX_DETAILS)
                .map(line -> text(line, MAX_LINE)).toList());
        if (lines.size() > MAX_DETAILS) {
            kept.add("and " + (lines.size() - kept.size()) + " more");
        }
        return List.copyOf(kept);
    }

    private static String text(String value, int max) {
        return value == null ? "" : Names.truncate(Names.oneLine(value).strip(), max);
    }

    private static String optional(String value, int max) {
        return value == null || value.isBlank() ? null : shorten(value, max);
    }

    private static void put(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }

    private static String value(JsonNode node, String name) {
        JsonNode value = node.path(name);
        return value.isString() ? value.stringValue() : null;
    }
}
