// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.problem;

import com.canarealm.core.rules.Finding;
import java.util.List;

public record Opening(Finding finding, List<OpenProblem> replaces) {

    public Opening {
        replaces = List.copyOf(replaces);
    }
}
