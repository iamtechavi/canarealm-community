// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.undo;

public record UndoRequest(Long problemId, boolean skipDeletions) {

    public String query() {
        StringBuilder query = new StringBuilder();
        if (problemId != null) {
            query.append("problem=").append(problemId);
        }
        if (skipDeletions) {
            query.append(query.isEmpty() ? "" : "&").append("deletions=skip");
        }
        return query.isEmpty() ? "" : "?" + query;
    }

    public UndoRequest withDeletions(boolean skip) {
        return new UndoRequest(problemId, skip);
    }
}
