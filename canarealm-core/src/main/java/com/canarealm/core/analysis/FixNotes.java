// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.problem.OpenProblem;
import com.canarealm.core.snapshot.StoredChange;
import java.util.Optional;

@FunctionalInterface
public interface FixNotes {

    FixNotes NONE = (change, problem) -> Optional.empty();

    Optional<String> note(StoredChange change, OpenProblem problem);
}
