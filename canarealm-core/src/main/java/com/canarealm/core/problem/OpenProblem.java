// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.problem;

import com.canarealm.core.rules.Severity;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record OpenProblem(long id, String ruleId, String subjectKey, Severity severity, String title,
        JsonNode resolveData, long openedChangeId, long openedSnapshotId, Instant openedAt, List<String> causePaths) {

    public OpenProblem {
        causePaths = List.copyOf(causePaths);
    }

    public String key() {
        return ruleId + " " + subjectKey;
    }

    public OpenProblem movedTo(String newSubjectKey, JsonNode newResolveData) {
        return new OpenProblem(id, ruleId, newSubjectKey, severity, title, newResolveData, openedChangeId, openedSnapshotId,
                openedAt, causePaths);
    }
}
