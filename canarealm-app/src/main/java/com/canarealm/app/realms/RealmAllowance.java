// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import java.util.Optional;

@FunctionalInterface
public interface RealmAllowance {

    String NOT_IN_THIS_BUILD = "this build has no Pro module, so it watches one realm";

    Optional<String> refused();

    static RealmAllowance notInThisBuild() {
        return () -> Optional.of(NOT_IN_THIS_BUILD);
    }
}
