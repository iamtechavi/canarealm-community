// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.util.Optional;

public interface PageActions {

    Optional<PageAction> forChange(long changeId);

    Optional<PageAction> forProblem(long problemId);
}
