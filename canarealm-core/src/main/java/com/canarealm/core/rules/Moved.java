// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import tools.jackson.databind.JsonNode;

public record Moved(String subjectKey, JsonNode resolveData) {

    public Moved {
        subjectKey = Finding.limitKey(subjectKey);
    }
}
