// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.app.realms.RealmSettings;
import com.canarealm.app.realms.RealmState;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.core.config.KeycloakTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;

public interface WatchedRealms {

    String REFUSED = "{}, but {}; Canarealm watches only realm '{}'. The history of the other realms is kept";

    enum How {
        FIRST("the first realm"),
        LISTED("listed in canarealm.keycloak.realms"),
        FOUND("found on the Keycloak server (all-realms)");

        private final String text;

        How(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
    }

    record Entry(String name, boolean watched, How how, String notWatched, RealmState state) {
    }

    RealmSettings settings();

    KeycloakTarget primaryTarget();

    RealmStates states();

    List<String> watched();

    Optional<RealmWatch> watch(String realm);

    Optional<String> refusal();

    List<Entry> entries();

    void startupLog();

    default String primary() {
        return primaryTarget().realm();
    }

    default boolean multi() {
        return watched().size() > 1;
    }

    default boolean isWatched(String realm) {
        return watched().contains(realm);
    }

    default List<String> notWatchedConfigured() {
        List<String> names = new ArrayList<>(settings().listed());
        names.removeAll(watched());
        return names;
    }

    default List<String> lost() {
        return List.of();
    }

    default Optional<String> listingError() {
        return Optional.empty();
    }

    default boolean findsUngranted() {
        return true;
    }

    static String configured(RealmSettings settings) {
        List<String> more = settings.more();
        if (more.isEmpty()) {
            return "canarealm.keycloak.all-realms is true";
        }
        return "More realms are configured (canarealm.keycloak.realms: " + String.join(", ", more) + ")"
                + (settings.allRealms() ? " and canarealm.keycloak.all-realms is true" : "");
    }

    static void logSettingNotes(Logger log, RealmSettings settings) {
        if (!settings.duplicates().isEmpty()) {
            log.info("Realm{} {} listed more than once; each realm is watched once",
                    settings.duplicates().size() == 1 ? "" : "s", quoted(settings.duplicates()));
        }
        if (!settings.allRealms() && !settings.exclude().equals(List.of("master"))
                && !settings.exclude().isEmpty()) {
            log.info("canarealm.keycloak.exclude-realms has no effect without canarealm.keycloak.all-realms=true");
        }
    }

    static String quoted(List<String> names) {
        return names.stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "));
    }
}
