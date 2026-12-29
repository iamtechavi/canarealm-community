// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.core.snapshot.CheckResult;

@FunctionalInterface
public interface AfterCheck {

    void checked(String realm, CheckResult result);
}
