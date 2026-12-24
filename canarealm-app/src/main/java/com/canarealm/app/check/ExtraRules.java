// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.rules.Rule;
import java.util.List;

public record ExtraRules(List<Rule> rules, String note) {

    public ExtraRules {
        rules = List.copyOf(rules);
        note = note == null ? "" : note;
    }
}
