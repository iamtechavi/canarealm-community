// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.describe.Names.plain;
import static com.canarealm.core.describe.Names.quoted;
import static com.canarealm.core.snapshot.RealmDocument.CLIENTS;
import static com.canarealm.core.snapshot.RealmDocument.CLIENT_SCOPES;
import static com.canarealm.core.snapshot.RealmDocument.CONFIG;
import static com.canarealm.core.rules.RealmFacts.ROLES_SCOPE;

import com.canarealm.core.describe.ChangeDescriber;
import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.diff.KeycloakDefaults;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.snapshot.CanonicalPath;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class ProtocolMapperRule implements Rule {

    public static final String ID = "protocol-mapper";

    private static final String KIND = "kind";
    private static final String DELETED = "deleted";
    private static final String CHANGED = "changed";
    private static final String OWNER = "owner";
    private static final String POINTER = "pointer";
    private static final String BEFORE = "before";
    private static final String TYPE = "type";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<String> sections() {
        return Set.of(CLIENTS, CLIENT_SCOPES);
    }

    @Override
    public List<Finding> findings(RuleInput input) {
        List<Finding> findings = new ArrayList<>();
        Map<List<String>, List<Difference>> changed = new LinkedHashMap<>();
        for (Difference difference : input.diff().realmDifferences()) {
            List<String> mapper = ChangeDescriber.mapperPath(difference.path());
            if (mapper == null || isRolesScope(mapper)) {
                continue;
            }
            int depth = difference.path().size();
            if (depth == mapper.size() && difference.kind() == DifferenceKind.REMOVED) {
                findings.add(deleted(input, List.copyOf(mapper), difference));
            } else if (depth > mapper.size() && !isRename(difference, mapper)
                    && !KeycloakDefaults.isNoise(difference, input.previous(), input.current())) {
                changed.computeIfAbsent(List.copyOf(mapper), ignored -> new ArrayList<>()).add(difference);
            }
        }
        changed.forEach((mapper, causes) -> findings.add(changed(input, mapper, causes,
                CanonicalPath.at(input.previous(), mapper), false)));
        return findings;
    }

    @Override
    public Resolution resolve(String subjectKey, JsonNode data, RuleInput input) {
        JsonNode current = input.current();
        List<String> ownerPath = CanonicalPath.segments(data.path(OWNER).asString());
        List<String> mapperPath = CanonicalPath.segments(data.path(POINTER).asString());
        if (!CanonicalPath.at(current, ownerPath).isObject()) {
            return Resolution.gone(owner(mapperPath) + " was deleted");
        }
        JsonNode now = CanonicalPath.at(current, mapperPath);
        JsonNode before = data.path(BEFORE);
        String name = mapperPath.getLast();
        if (!now.isObject()) {
            return data.path(KIND).asString().equals(DELETED) ? Resolution.open()
                    : Resolution.gone("protocol mapper " + quoted(name) + " was deleted");
        }
        if (KeycloakDefaults.sameMapper(before, now)) {
            return Resolution.fixed("protocol mapper " + quoted(name) + " of " + owner(mapperPath)
                    + " has its previous settings again");
        }
        if (data.path(KIND).asString().equals(DELETED)) {
            List<Difference> causes = new ArrayList<>();
            for (Difference difference : input.diff().realmDifferences()) {
                if (CanonicalPath.startsWith(difference.path(), mapperPath)) {
                    causes.add(difference);
                }
            }
            Finding followUp = changed(input, mapperPath, causes, before, true);
            return Resolution.fixed("a protocol mapper named " + quoted(name) + " exists again on " + owner(mapperPath)
                    + ", but with other settings than before", followUp);
        }
        return Resolution.open();
    }

    @Override
    public JsonNode carryOver(JsonNode openData, JsonNode newData) {
        if (!(newData instanceof ObjectNode data) || !openData.has(BEFORE)) {
            return newData;
        }
        ObjectNode merged = data.deepCopy();
        merged.set(BEFORE, openData.get(BEFORE).deepCopy());
        if (openData.has(TYPE)) {
            merged.set(TYPE, openData.get(TYPE).deepCopy());
        }
        return merged;
    }

    @Override
    public Optional<Moved> moved(String subjectKey, JsonNode data, Renames renames) {
        if (!(data instanceof ObjectNode object)) {
            return Optional.empty();
        }
        List<String> mapper = renames.apply(CanonicalPath.segments(data.path(POINTER).asString()));
        ObjectNode copy = object.deepCopy();
        copy.put(OWNER, CanonicalPath.pointer(mapper.subList(0, 2)));
        copy.put(POINTER, CanonicalPath.pointer(mapper));
        return copy.equals(data) ? Optional.empty() : Optional.of(new Moved(subject(mapper), copy));
    }

    private Finding deleted(RuleInput input, List<String> mapper, Difference cause) {
        JsonNode before = cause.before();
        String type = before.path("protocolMapper").asString("");
        ObjectNode data = data(mapper, DELETED, before);
        data.put(TYPE, type);
        String name = mapper.get(3);
        String summary = RealmFacts.mapperSummary(before);
        String claim = RealmFacts.claimOf(before);
        return new Finding(ID, Severity.DANGER, subject(mapper),
                "Protocol mapper " + quoted(name) + " was deleted from " + owner(mapper),
                reach(input, mapper) + " no longer contain what this mapper wrote" + (summary.isEmpty() ? "" : " (" + summary + ")")
                        + ". Applications that read this claim can fail or deny access."
                        + RealmFacts.claimEffects(claim.isEmpty() ? List.of() : List.of(claim)),
                "Re-create the mapper " + quoted(name) + (type.isEmpty() ? "" : " of type " + type) + " on " + owner(mapper)
                        + " with its previous settings (" + RealmFacts.mapperSettings(before) + "): " + consolePath(mapper)
                        + " > Add mapper > By configuration. The problem is closed when a mapper named " + quoted(name)
                        + " exists again; if its settings differ, a warning about the difference stays open.",
                List.of(cause), data);
    }

    private Finding changed(RuleInput input, List<String> mapper, List<Difference> causes, JsonNode before,
            boolean recreated) {
        List<String> details = new ArrayList<>();
        JsonNode now = CanonicalPath.at(input.current(), mapper);
        if (recreated) {
            details.add("it now has these settings: " + RealmFacts.mapperSettings(now));
        } else {
            for (Difference cause : causes) {
                details.add(ChangeDescriber.mapperDetail(cause, mapper.size(), input.previous(), input.current()));
            }
        }
        String name = mapper.get(3);
        return new Finding(ID, Severity.WARNING, subject(mapper),
                "Protocol mapper " + quoted(name) + " of " + owner(mapper)
                        + (recreated ? " was re-created with other settings" : " was changed"),
                (recreated ? "It was deleted and re-created with other settings than before; " : "Its settings changed: ")
                        + String.join("; ", details) + ". " + reach(input, mapper)
                        + " change with it: an application that reads the claim can break, or get data it did not get"
                        + " before.",
                "If the change was not intended, set the mapper back to its previous settings ("
                        + (recreated ? RealmFacts.mapperSettings(before) : previous(before, causes)) + "): "
                        + consolePath(mapper) + " > " + plain(name) + ". The problem is closed when the mapper has its"
                        + " previous settings again.",
                causes, data(mapper, CHANGED, before));
    }

    private static boolean isRename(Difference difference, List<String> mapper) {
        return difference.path().size() == mapper.size() + 1 && difference.path().getLast().equals("name");
    }

    private static ObjectNode data(List<String> mapper, String kind, JsonNode before) {
        ObjectNode data = JsonNodeFactory.instance.objectNode();
        data.put(KIND, kind);
        data.put(OWNER, CanonicalPath.pointer(mapper.subList(0, 2)));
        data.put(POINTER, CanonicalPath.pointer(mapper));
        data.set(BEFORE, before.deepCopy());
        if (before.has("protocolMapper")) {
            data.put(TYPE, before.path("protocolMapper").asString(""));
        }
        return data;
    }

    private static String previous(JsonNode before, List<Difference> causes) {
        List<String> values = new ArrayList<>();
        for (Difference cause : causes) {
            List<String> path = cause.path();
            List<String> rest = path.subList(4, path.size());
            List<String> keyPath = rest.size() > 1 && rest.getFirst().equals(CONFIG) ? rest.subList(1, rest.size()) : rest;
            String key = String.join(".", keyPath);
            JsonNode value = CanonicalPath.at(before, rest);
            values.add(quoted(key) + " " + (value.isMissingNode() ? "not set"
                    : Names.hidesValue(keyPath.getLast()) ? "as before" : "= " + Names.value(value)));
        }
        return String.join(", ", values);
    }

    private static String subject(List<String> mapper) {
        String owner = mapper.getFirst().equals(CLIENTS) ? "client:" : "clientScope:";
        return owner + mapper.get(1) + "|mapper:" + mapper.get(3);
    }

    private static String owner(List<String> mapper) {
        return (mapper.getFirst().equals(CLIENTS) ? "client " : "client scope ") + quoted(mapper.get(1));
    }

    private static String reach(RuleInput input, List<String> mapper) {
        if (mapper.getFirst().equals(CLIENTS)) {
            return "Tokens of client " + quoted(mapper.get(1));
        }
        return "Tokens of every client that uses client scope " + quoted(mapper.get(1)) + " ("
                + RealmFacts.usage(input.current(), mapper.get(1)).replaceFirst("^It is ", "").replaceAll("\\.$", "") + ")";
    }

    private static String consolePath(List<String> mapper) {
        String name = plain(mapper.get(1));
        return mapper.getFirst().equals(CLIENTS)
                ? "Clients > " + name + " > Client scopes > " + name + "-dedicated"
                : "Client scopes > " + name + " > Mappers";
    }

    private static boolean isRolesScope(List<String> mapper) {
        return mapper.getFirst().equals(CLIENT_SCOPES) && mapper.get(1).equals(ROLES_SCOPE);
    }
}
