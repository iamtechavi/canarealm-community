// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import com.canarealm.core.alert.Alert;

public record QueuedNotification(String channel, Alert alert) {
}
