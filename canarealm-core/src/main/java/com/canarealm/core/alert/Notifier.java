// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import java.time.Duration;

public interface Notifier {

    String channel();

    void send(PendingNotification notification);

    default Duration pauseBetweenSends() {
        return Duration.ZERO;
    }
}
