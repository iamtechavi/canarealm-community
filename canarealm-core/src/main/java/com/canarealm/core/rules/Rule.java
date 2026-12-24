// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import com.canarealm.core.diff.Renames;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

public interface Rule {

    String id();

    Set<String> sections();

    List<Finding> findings(RuleInput input);

    Resolution resolve(String subjectKey, JsonNode resolveData, RuleInput input);

    default JsonNode carryOver(JsonNode openData, JsonNode newData) {
        return newData;
    }

    default Finding replacing(Finding finding, JsonNode openData, RuleInput input) {
        return finding.withResolveData(carryOver(openData, finding.resolveData()));
    }

    default Optional<Moved> moved(String subjectKey, JsonNode resolveData, Renames renames) {
        return Optional.empty();
    }
}
