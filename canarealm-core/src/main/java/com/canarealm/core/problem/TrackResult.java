// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.problem;

import java.util.List;

public record TrackResult(List<Closing> resolved, List<Closing> replaced, List<Opening> opened,
        List<OpenProblem> stillOpen, List<OpenProblem> moved, List<String> notes) {

    public TrackResult {
        resolved = List.copyOf(resolved);
        replaced = List.copyOf(replaced);
        opened = List.copyOf(opened);
        stillOpen = List.copyOf(stillOpen);
        moved = List.copyOf(moved);
        notes = List.copyOf(notes);
    }
}
