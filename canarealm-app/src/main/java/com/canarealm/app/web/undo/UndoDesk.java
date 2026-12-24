// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.undo;

import java.util.Map;
import java.util.Optional;

public interface UndoDesk {

    Optional<UndoPreview> preview(long changeId, UndoRequest request);

    UndoSubmission submit(long changeId, UndoRequest request, String planDigest, Map<String, String> typed,
            String requestedBy);
}
