// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import java.util.Set;
import java.util.TreeSet;

public record AlertChannels(Set<String> names) {

    public AlertChannels {
        names = Set.copyOf(new TreeSet<>(names));
    }

    @Override
    public String toString() {
        return new TreeSet<>(names).toString();
    }
}
