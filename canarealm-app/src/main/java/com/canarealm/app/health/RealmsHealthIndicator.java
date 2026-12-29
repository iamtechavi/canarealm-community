// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.health;

import com.canarealm.app.check.WatchedRealms;
import com.canarealm.app.realms.RealmState;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

public class RealmsHealthIndicator implements HealthIndicator {

    private final WatchedRealms realms;

    public RealmsHealthIndicator(WatchedRealms realms) {
        this.realms = realms;
    }

    @Override
    public Health health() {
        Map<String, Object> details = new LinkedHashMap<>();
        int cannotCheck = 0;
        for (String name : realms.watched()) {
            RealmState state = realms.states().state(name);
            Map<String, Object> realm = new LinkedHashMap<>();
            realm.put("access", state.access().code());
            if (state.lastCheck() != null) {
                realm.put("lastCheck", state.lastCheck().toString());
                realm.put("outcome", state.outcome());
            }
            realm.put("failedInARow", state.failedInARow());
            if (state.cannotCheck()) {
                cannotCheck++;
            }
            details.put(name, realm);
        }
        return Health.up().withDetail("watched", realms.watched().size()).withDetail("cannotCheck", cannotCheck)
                .withDetail("realms", details).build();
    }
}
