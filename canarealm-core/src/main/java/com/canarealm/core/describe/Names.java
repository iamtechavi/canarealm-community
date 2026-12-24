// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.describe;

import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.SecretMasker;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public final class Names {

    public static final int MAX_VALUE_LENGTH = 80;

    public static final int MAX_SENTENCE_LENGTH = 1000;

    private static final Set<String> HIDDEN_VALUE_KEYS = Set.of("claim.value", "attribute.value");

    private Names() {
    }

    public static String quoted(String name) {
        return "'" + truncate(oneLine(name), MAX_VALUE_LENGTH) + "'";
    }

    public static String plain(String name) {
        return truncate(oneLine(name), MAX_VALUE_LENGTH);
    }

    public static String value(JsonNode value) {
        if (value == null || value.isMissingNode()) {
            return "nothing";
        }
        if (value.isString()) {
            return quoted(value.stringValue());
        }
        if (value.isValueNode()) {
            return value.toString();
        }
        return truncate(CanonicalJson.write(value), MAX_VALUE_LENGTH);
    }

    public static String text(JsonNode value) {
        if (value == null || value.isMissingNode()) {
            return "";
        }
        return value.isString() ? value.stringValue() : CanonicalJson.write(value);
    }

    public static String listed(List<String> values, int shown) {
        StringBuilder text = new StringBuilder();
        int count = Math.min(shown, values.size());
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                text.append(i == count - 1 && values.size() == count ? " and " : ", ");
            }
            text.append(quoted(values.get(i)));
        }
        if (values.size() > count) {
            text.append(" and ").append(values.size() - count).append(" more");
        }
        return text.toString();
    }

    public static boolean hidesValue(String key) {
        return HIDDEN_VALUE_KEYS.contains(key) || SecretMasker.isSecretKey(key);
    }

    public static String truncate(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, max - 3) + "...";
    }

    public static String oneLine(String text) {
        return text.replace('\r', ' ').replace('\n', ' ');
    }
}
