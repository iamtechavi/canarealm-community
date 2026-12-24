// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

public record Alert(NotificationKind kind, String subject, String body, ChatSummary chat) {

    public static final String PROBLEM_ID = "{problem-id}";

    public Alert(NotificationKind kind, String subject, String body) {
        this(kind, subject, body, null);
    }

    public Alert forProblem(long problemId) {
        return new Alert(kind, subject, body.replace(PROBLEM_ID, String.valueOf(problemId)),
                chat == null ? null : chat.forProblem(problemId));
    }
}
