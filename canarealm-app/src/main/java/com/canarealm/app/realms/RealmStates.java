// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.realms;

import com.canarealm.app.realms.RealmState.Access;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.keycloak.IncompleteRealmReadException;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.RealmNotFoundException;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.RealmDocument;
import com.canarealm.core.snapshot.SecretRedactor;
import com.canarealm.core.snapshot.SnapshotSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

public final class RealmStates {

    public static final String MASTER = "master";

    public static final String READER_ROLE = "canarealm-reader-realms";

    public static final List<String> READER_ROLES = List.of("view-realm", "view-clients", "view-events",
            "view-identity-providers");

    private static final Logger log = LoggerFactory.getLogger(RealmStates.class);

    private final KeycloakTarget primary;
    private final SecretRedactor redactor;
    private final Map<String, RealmState> states = new ConcurrentHashMap<>();
    private final Set<String> read = ConcurrentHashMap.newKeySet();

    public RealmStates(KeycloakTarget primary) {
        this.primary = primary;
        this.redactor = new SecretRedactor(primary.knownSecrets());
    }

    public RealmState state(String realm) {
        return states.getOrDefault(realm, RealmState.notChecked(realm));
    }

    public Map<String, RealmState> all() {
        return new LinkedHashMap<>(states);
    }

    public SnapshotSource tracking(String realm, SnapshotSource source) {
        return () -> {
            try {
                JsonNode document = source.collect();
                readable(realm, document);
                return document;
            } catch (RuntimeException e) {
                failed(realm, e);
                throw e;
            }
        };
    }

    public void checked(String realm, CheckResult result) {
        states.compute(realm, (name, old) -> {
            RealmState current = old == null ? RealmState.notChecked(name) : old;
            boolean failed = result.outcome() == CheckOutcome.FAILED;
            return new RealmState(name, current.access(), current.detail(), result.startedAt(), result.outcome().code(),
                    failed ? current.failedInARow() + 1 : 0, current.notVisible());
        });
    }

    public void unusable(String realm, String detail) {
        states.compute(realm, (name, old) -> {
            RealmState current = old == null ? RealmState.notChecked(name) : old;
            return new RealmState(name, Access.UNKNOWN, redactor.redact(detail), current.lastCheck(), "failed",
                    current.failedInARow(), current.notVisible());
        });
    }

    public String readerRealmOf(String realm) {
        return primary.readerFollowsRealm() ? realm : primary.readerRealm();
    }

    public String readerClientId() {
        return primary.reader().clientId();
    }

    public String advice(String realm) {
        String readerRealm = readerRealmOf(realm);
        String client = "client '" + primary.reader().clientId() + "'";
        if (readerRealm.equals(MASTER)) {
            return "add the roles " + roles() + " of client '" + realm + "-realm' to the master realm role '"
                    + READER_ROLE + "' (or, without that role, give them to " + client + " of realm master on its"
                    + " service account and in its dedicated scope; see docs/realms.md)";
        }
        if (readerRealm.equals(realm)) {
            return "give the service account of " + client + " in realm " + realm + " the realm-management roles "
                    + roles() + " (see docs/reader-permissions.md)";
        }
        return "a client of realm " + readerRealm + " can read only realm " + readerRealm + "; use a reader client in"
                + " the master realm (canarealm.keycloak.reader.realm=master, see docs/realms.md)";
    }

    public static String roles() {
        return String.join(", ", READER_ROLES.subList(0, READER_ROLES.size() - 1)) + " and " + READER_ROLES.getLast();
    }

    private void readable(String realm, JsonNode document) {
        List<String> hidden = new ArrayList<>();
        document.path(RealmDocument.NOT_VISIBLE).forEach(node -> hidden.add(node.asString()));
        update(realm, Access.READABLE, null, hidden);
    }

    private void failed(String realm, RuntimeException e) {
        Access access = classify(e);
        String message = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
                : redactor.redact(e.getMessage());
        update(realm, access, message, List.of());
    }

    private void update(String realm, Access access, String detail, List<String> hidden) {
        RealmState old = state(realm);
        boolean readBefore = access == Access.READABLE ? !read.add(realm) : read.contains(realm);
        states.put(realm, new RealmState(realm, access, detail, old.lastCheck(), old.outcome(), old.failedInARow(),
                hidden.isEmpty() && access != Access.READABLE ? old.notVisible() : hidden));
        if (old.access() == access) {
            return;
        }
        switch (access) {
            case NO_ACCESS -> log.warn("Realm '{}' at {} cannot be read: {}; the other realms are checked as usual",
                    realm, primary.url(), advice(realm));
            case NOT_FOUND -> log.warn("Realm '{}' was not found at {} (HTTP 404): it may have been deleted or renamed;"
                    + " Canarealm keeps its history", realm, primary.url());
            case READABLE -> {
                if (old.access() == Access.NO_ACCESS || old.access() == Access.NOT_FOUND) {
                    log.info("Realm '{}' at {} can be read {}", realm, primary.url(), readBefore ? "again" : "now");
                }
            }
            default -> { }
        }
    }

    static Access classify(Throwable failure) {
        for (Throwable e = failure; e != null; e = e.getCause() == e ? null : e.getCause()) {
            if (e instanceof RealmNotFoundException) {
                return Access.NOT_FOUND;
            }
            if (e instanceof IncompleteRealmReadException || e instanceof KeycloakAccessDeniedException) {
                return Access.NO_ACCESS;
            }
        }
        return Access.UNKNOWN;
    }
}
