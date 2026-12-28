// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

@FunctionalInterface
public interface ProStatusSource {

    ProStatus current();
}
