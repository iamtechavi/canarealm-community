// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import java.util.List;

public final class FreeRules {

    private FreeRules() {
    }

    public static List<Rule> all() {
        return List.of(new ScopeMappingRule(), new DefaultScopeRemovedRule(), new ProtocolMapperRule());
    }
}
