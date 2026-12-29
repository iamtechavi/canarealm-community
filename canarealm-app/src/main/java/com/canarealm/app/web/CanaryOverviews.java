// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.util.Optional;

@FunctionalInterface
public interface CanaryOverviews {

    Optional<CanaryOverview> forRealm(String realm);

    static CanaryOverview of(CanaryOverviews overviews, CanaryOverview primary, ScopedRealm realm) {
        if (overviews != null) {
            return overviews.forRealm(realm.name()).orElse(null);
        }
        return realm.primary() ? primary : null;
    }
}
