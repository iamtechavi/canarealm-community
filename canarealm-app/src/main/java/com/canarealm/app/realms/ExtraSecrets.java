// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import java.util.List;

@FunctionalInterface
public interface ExtraSecrets {

    List<String> secrets();
}
