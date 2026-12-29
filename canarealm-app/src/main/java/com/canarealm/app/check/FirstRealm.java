// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.app.realms.RealmAllowance;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.core.config.KeycloakTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FirstRealm implements WatchedRealms {

    private static final Logger log = LoggerFactory.getLogger(WatchedRealms.class);

    private final RealmSettings settings;
    private final RealmWatch primary;
    private final RealmAllowance allowance;
    private final RealmStates states;
    private volatile boolean settled;
    private volatile String refusal;

    public FirstRealm(RealmSettings settings, RealmWatch primary, RealmAllowance allowance, RealmStates states) {
        this.settings = settings;
        this.primary = primary;
        this.allowance = allowance;
        this.states = states;
    }

    @Override
    public RealmSettings settings() {
        return settings;
    }

    @Override
    public KeycloakTarget primaryTarget() {
        return primary.target();
    }

    @Override
    public RealmStates states() {
        return states;
    }

    @Override
    public List<String> watched() {
        if (!settled) {
            settle();
        }
        return List.of(primary());
    }

    @Override
    public Optional<RealmWatch> watch(String realm) {
        return realm != null && isWatched(realm) ? Optional.of(primary) : Optional.empty();
    }

    @Override
    public Optional<String> refusal() {
        watched();
        return Optional.ofNullable(refusal);
    }

    @Override
    public List<Entry> entries() {
        watched();
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(primary(), true, How.FIRST, null, states.state(primary())));
        for (String name : settings.listed()) {
            if (!name.equals(primary())) {
                entries.add(new Entry(name, false, How.LISTED, "needs Canarealm Pro", states.state(name)));
            }
        }
        return List.copyOf(entries);
    }

    @Override
    public void startupLog() {
        watched();
        WatchedRealms.logSettingNotes(log, settings);
    }

    private synchronized void settle() {
        if (settled) {
            return;
        }
        if (settings.several()) {
            refusal = allowance.refused().orElse(RealmAllowance.NOT_IN_THIS_BUILD);
            log.warn(REFUSED, WatchedRealms.configured(settings), refusal, primary());
        }
        settled = true;
    }
}
