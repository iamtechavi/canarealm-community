// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

public record UndoOverview(boolean on, String state, String writerClientId, String writerRealm, boolean writerRealmDefault,
        boolean secretSet, String writesTo) {
}
