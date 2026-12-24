// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import java.time.Instant;
import java.util.List;

public interface NotificationOutbox {

    List<PendingNotification> due(String channel, Instant now, int limit);

    void markSent(long notificationId, Instant sentAt);

    void markRetry(long notificationId, int attempts, Instant attemptedAt, Instant nextAttemptAt, String error);

    void markFailed(long notificationId, int attempts, Instant attemptedAt, String error);
}
