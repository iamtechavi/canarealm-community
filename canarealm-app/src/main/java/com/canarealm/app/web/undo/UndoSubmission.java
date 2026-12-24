// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.undo;

import java.util.Map;

public record UndoSubmission(Kind kind, Long runId, String message, Map<String, String> errors, UndoPreview preview) {

    public enum Kind {
        STARTED,
        REFUSED,
        INVALID_CONFIRMATION,
        NOT_FOUND
    }

    public UndoSubmission {
        errors = errors == null ? Map.of() : Map.copyOf(errors);
    }

    public static UndoSubmission started(long runId) {
        return new UndoSubmission(Kind.STARTED, runId, null, Map.of(), null);
    }

    public static UndoSubmission refused(String message) {
        return new UndoSubmission(Kind.REFUSED, null, message, Map.of(), null);
    }

    public static UndoSubmission notFound() {
        return new UndoSubmission(Kind.NOT_FOUND, null, null, Map.of(), null);
    }

    public static UndoSubmission invalid(Map<String, String> errors, UndoPreview preview) {
        return new UndoSubmission(Kind.INVALID_CONFIRMATION, null, null, errors, preview);
    }
}
