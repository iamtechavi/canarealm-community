// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.CanonicalJson;
import java.util.List;
import tools.jackson.databind.JsonNode;

final class RuleTesting {

    private RuleTesting() {
    }

    static List<Finding> findings(Rule rule, JsonNode before, JsonNode after) {
        return rule.findings(input(before, after));
    }

    static RuleInput input(JsonNode before, JsonNode after) {
        JsonNode previous = LabSamples.reparse(before);
        JsonNode current = LabSamples.reparse(after);
        return new RuleInput(previous, current, CanonicalDiff.compare(previous, current));
    }

    static boolean resolved(Rule rule, Finding finding, JsonNode document) {
        return resolution(rule, finding, document, document).closes();
    }

    static Resolution resolution(Rule rule, Finding finding, JsonNode before, JsonNode after) {
        JsonNode stored = CanonicalJson.parse(CanonicalJson.write(finding.resolveData()));
        return rule.resolve(finding.subjectKey(), stored, input(before, after));
    }
}
