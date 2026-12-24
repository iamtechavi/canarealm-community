// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

public record PendingNotification(long id, long problemId, NotificationKind kind, String channel, String subject,
        String body, int attempts, ChatSummary chat) {

    public PendingNotification(long id, long problemId, NotificationKind kind, String channel, String subject,
            String body, int attempts) {
        this(id, problemId, kind, channel, subject, body, attempts, null);
    }

    @Override
    public String toString() {
        return "PendingNotification[id=" + id + ", problemId=" + problemId + ", kind=" + kind + ", channel=" + channel
                + ", attempts=" + attempts + "]";
    }
}
