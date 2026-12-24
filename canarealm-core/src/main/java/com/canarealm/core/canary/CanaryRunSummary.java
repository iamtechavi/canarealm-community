// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

import java.time.Instant;

public record CanaryRunSummary(long id, Instant startedAt, CanaryOutcome outcome) {
}
