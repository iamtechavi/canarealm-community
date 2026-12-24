// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.rules.Rule;
import java.util.List;

public record RiskRules(List<Rule> rules) {

    public RiskRules {
        rules = List.copyOf(rules);
    }

    public List<String> ids() {
        return rules.stream().map(Rule::id).toList();
    }

    public boolean loaded(String ruleId) {
        return ids().contains(ruleId);
    }
}
