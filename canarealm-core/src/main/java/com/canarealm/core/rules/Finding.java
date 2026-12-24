// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import com.canarealm.core.describe.Names;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.snapshot.CanonicalJson;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record Finding(String ruleId, Severity severity, String subjectKey, String title, String explanation,
        String suggestedFix, List<Difference> causes, JsonNode resolveData) {

    public static final int MAX_SUBJECT_KEY_LENGTH = 512;

    public static final int MAX_TITLE_LENGTH = 500;

    private static final int HASH_LENGTH = 16;

    public Finding {
        causes = List.copyOf(causes);
        subjectKey = limitKey(subjectKey);
        title = Names.truncate(Names.oneLine(title), MAX_TITLE_LENGTH);
    }

    public static String limitKey(String key) {
        if (key.length() <= MAX_SUBJECT_KEY_LENGTH) {
            return key;
        }
        String hash = CanonicalJson.sha256Hex(key).substring(0, HASH_LENGTH);
        return key.substring(0, MAX_SUBJECT_KEY_LENGTH - HASH_LENGTH - 1) + "#" + hash;
    }

    public String key() {
        return ruleId + " " + subjectKey;
    }

    public Finding withResolveData(JsonNode data) {
        return new Finding(ruleId, severity, subjectKey, title, explanation, suggestedFix, causes, data);
    }

    public Finding withCausesOf(Finding other) {
        List<Difference> merged = new ArrayList<>(causes);
        for (Difference cause : other.causes) {
            if (!merged.contains(cause)) {
                merged.add(cause);
            }
        }
        return new Finding(ruleId, severity, subjectKey, title, explanation, suggestedFix, merged, resolveData);
    }
}
