// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.events.AttributedItem;
import com.canarealm.core.events.EventReadStatus;
import com.canarealm.core.problem.OpenProblem;
import java.time.Instant;
import java.util.List;

public record ChangeAnalysis(long realmId, long changeId, long snapshotId, Instant analyzedAt,
        EventReadStatus adminEvents, String note, List<AttributedItem> items, List<ResolvedProblem> resolved,
        List<NewProblem> opened, List<OpenProblem> moved) {

    public ChangeAnalysis {
        items = List.copyOf(items);
        resolved = List.copyOf(resolved);
        opened = List.copyOf(opened);
        moved = List.copyOf(moved);
    }

    public ChangeAnalysis(long realmId, long changeId, long snapshotId, Instant analyzedAt, EventReadStatus adminEvents,
            String note, List<AttributedItem> items, List<ResolvedProblem> resolved, List<NewProblem> opened) {
        this(realmId, changeId, snapshotId, analyzedAt, adminEvents, note, items, resolved, opened, List.of());
    }

    public long fixedCount() {
        return resolved.stream().filter(problem -> problem.kind() == ResolvedProblem.Kind.FIXED).count();
    }

    public long replacedCount() {
        return resolved.stream().filter(problem -> problem.kind() == ResolvedProblem.Kind.REPLACED).count();
    }

    public String summary() {
        StringBuilder summary = new StringBuilder();
        summary.append(items.size()).append(items.size() == 1 ? " change item" : " change items")
                .append(", admin events ").append(adminEvents.code())
                .append(", problems opened ").append(opened.size())
                .append(", resolved ").append(fixedCount());
        long replaced = replacedCount();
        if (replaced > 0) {
            summary.append(", replaced ").append(replaced);
        }
        if (!moved.isEmpty()) {
            summary.append(", moved ").append(moved.size());
        }
        if (note != null) {
            summary.append(" (").append(note).append(')');
        }
        return summary.toString();
    }
}
