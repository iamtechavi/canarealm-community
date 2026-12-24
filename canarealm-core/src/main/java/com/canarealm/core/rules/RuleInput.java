// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import com.canarealm.core.diff.Diff;
import com.canarealm.core.diff.Renames;
import tools.jackson.databind.JsonNode;

public record RuleInput(JsonNode previous, JsonNode current, Diff diff, Renames renames) {

    public RuleInput(JsonNode previous, JsonNode current, Diff diff) {
        this(previous, current, diff, Renames.none());
    }
}
