// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

public final class SecretMasker {

    public static final String MASK = "**********";

    static final int MIN_SUBSTRING_SECRET_LENGTH = 8;

    private static final Pattern VAULT_REFERENCE = Pattern.compile("^\\$\\{vault\\.(.+?)}$");

    private static final List<String> SECRET_KEY_ENDINGS = List.of(
            "secret", "password", "passwd", "passphrase", "credential",
            "privatekey", "apikey", "secretkey", "secretrotated", "accesstoken", "apitoken", "authtoken", "bearertoken");

    private static final Set<String> SECRET_LAST_WORDS = Set.of("pwd");

    private static final Set<String> DATA_KEYED_MAPS = Set.of("clientRoles", "clientMappings");

    private final List<String> knownSecrets;

    public SecretMasker(Collection<String> knownSecrets) {
        this.knownSecrets = knownSecrets.stream()
                .filter(Objects::nonNull)
                .filter(secret -> !secret.isBlank())
                .distinct()
                .toList();
    }

    public static SecretMasker keyNamesOnly() {
        return new SecretMasker(List.of());
    }

    public static boolean isSecretKey(String key) {
        String compact = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        for (String ending : SECRET_KEY_ENDINGS) {
            if (compact.endsWith(ending)) {
                return true;
            }
        }
        List<String> words = words(key);
        return !words.isEmpty() && SECRET_LAST_WORDS.contains(words.getLast());
    }

    public void mask(JsonNode node) {
        if (node instanceof ObjectNode object) {
            maskObject(object);
        } else if (node instanceof ArrayNode array) {
            maskArray(array);
        }
    }

    public boolean containsKnownSecret(String text) {
        if (text == null) {
            return false;
        }
        for (String secret : knownSecrets) {
            if (text.equals(secret) || (secret.length() >= MIN_SUBSTRING_SECRET_LENGTH && text.contains(secret))) {
                return true;
            }
        }
        return false;
    }

    public boolean containsKnownSecret(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> property : object.properties()) {
                if (containsKnownSecret(property.getKey()) || containsKnownSecret(property.getValue())) {
                    return true;
                }
            }
            return false;
        }
        if (node instanceof ArrayNode array) {
            for (JsonNode element : array) {
                if (containsKnownSecret(element)) {
                    return true;
                }
            }
            return false;
        }
        return node != null && node.isString() && containsKnownSecret(node.stringValue());
    }

    private void maskObject(ObjectNode object) {
        for (String name : List.copyOf(object.propertyNames())) {
            JsonNode value = object.get(name);
            if (value.isObject()) {
                if (DATA_KEYED_MAPS.contains(name)) {
                    maskDataKeyedMap((ObjectNode) value);
                } else {
                    maskObject((ObjectNode) value);
                }
            } else if (value.isArray() && isSecretKey(name) && onlyScalars(value)) {
                object.set(name, maskedArray((ArrayNode) value));
            } else if (value.isArray()) {
                maskArray((ArrayNode) value);
            } else if (isSecretKey(name)) {
                object.set(name, maskedScalar(value));
            } else if (value.isString() && containsKnownSecret(value.stringValue())) {
                object.put(name, MASK);
            }
        }
    }

    private void maskDataKeyedMap(ObjectNode map) {
        for (String name : List.copyOf(map.propertyNames())) {
            JsonNode value = map.get(name);
            if (value.isObject()) {
                maskObject((ObjectNode) value);
            } else if (value.isArray()) {
                maskArray((ArrayNode) value);
            } else if (value.isString() && containsKnownSecret(value.stringValue())) {
                map.put(name, MASK);
            }
        }
    }

    private void maskArray(ArrayNode array) {
        for (int i = 0; i < array.size(); i++) {
            JsonNode element = array.get(i);
            if (element instanceof ObjectNode object) {
                maskObject(object);
            } else if (element instanceof ArrayNode nested) {
                maskArray(nested);
            } else if (element.isString() && containsKnownSecret(element.stringValue())) {
                array.set(i, StringNode.valueOf(MASK));
            }
        }
    }

    private ArrayNode maskedArray(ArrayNode values) {
        ArrayNode masked = values.arrayNode();
        for (JsonNode value : values) {
            masked.add(maskedScalar(value));
        }
        return masked;
    }

    private static JsonNode maskedScalar(JsonNode value) {
        if (value.isNull() || value.isBoolean() || value.isMissingNode()) {
            return value;
        }
        if (value.isString()) {
            String text = value.stringValue();
            if (text.isEmpty() || text.equals(MASK) || VAULT_REFERENCE.matcher(text).matches()) {
                return value;
            }
        }
        return StringNode.valueOf(MASK);
    }

    private static boolean onlyScalars(JsonNode array) {
        for (JsonNode element : array) {
            if (element.isContainer()) {
                return false;
            }
        }
        return true;
    }

    static List<String> words(String key) {
        List<String> words = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                flush(current, words);
                continue;
            }
            if (Character.isUpperCase(c) && i > 0 && !Character.isUpperCase(key.charAt(i - 1))) {
                flush(current, words);
            }
            current.append(Character.toLowerCase(c));
        }
        flush(current, words);
        return words;
    }

    private static void flush(StringBuilder current, List<String> words) {
        if (!current.isEmpty()) {
            words.add(current.toString());
            current.setLength(0);
        }
    }
}
