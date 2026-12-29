// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

public final class UiFixtures {

    public static final String HOSTILE = "<script>alert('x')</script> & \"quoted\"";
    public static final String ADMIN_USER_ID = "admin-user-id-never-shown";
    public static final String ADMIN_IP = "203.0.113.77";
    public static final String INCIDENT_SENTENCE = "Role SALES_MANAGER was added to the realm scope mapping of client scope"
            + " 'roles'";
    public static final String DANGER_TITLE = "Role SALES_MANAGER was added to client scope 'roles'";
    public static final String WHY = "Client scope 'roles' had no role scope mappings, so Keycloak applied it to every user.";
    public static final String FIX = "Remove role SALES_MANAGER from the scope mapping of client scope 'roles'.";
    public static final Instant T0 = Instant.parse("2026-12-21T06:30:12Z");

    private static final String PRISTINE = """
            {"clientScopes":{"basic":{"name":"basic","scopeMappings":{"client":{},"realm":[]}},
             "roles":{"description":"OpenID Connect scope for add user roles to the access token","name":"roles",
                      "protocol":"openid-connect","scopeMappings":{"client":{},"realm":[]}}},
             "format":1,
             "realm":{"accessTokenLifespan":300,"realm":"shop"},
             "roles":{"customer":{"clientRole":false,"composite":false,"name":"customer"},
                      "support":{"clientRole":false,"composite":false,"name":"support"}}}
            """;
    private static final String BROKEN = """
            {"clientScopes":{"basic":{"name":"basic","scopeMappings":{"client":{},"realm":[]}},
             "roles":{"description":"OpenID Connect scope for add user roles to the access token","name":"roles",
                      "protocol":"openid-connect","scopeMappings":{"client":{},"realm":["SALES_MANAGER"]}}},
             "format":1,
             "realm":{"accessTokenLifespan":300,"realm":"shop"},
             "roles":{"SALES_MANAGER":{"clientRole":false,"composite":false,"description":"held by nobody",
                      "name":"SALES_MANAGER"},
                      "customer":{"clientRole":false,"composite":false,"name":"customer"},
                      "support":{"clientRole":false,"composite":false,"name":"support"}}}
            """;

    public record Ids(long realm, long change, long danger, long warning, long canary, long canaryRun,
            long notification) {
    }

    private UiFixtures() {
    }

    public static void clear(JdbcClient jdbc) {
        for (String table : List.of("undo_step", "undo_run", "canary_failure", "notification", "problem_change_item",
                "problem", "canary_run", "change_item_event", "change_event", "change_item", "change", "check_run",
                "snapshot_resource", "snapshot", "realm")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
    }

    public static Ids incident(JdbcClient jdbc, String serverUrl, String realmName) {
        return incident(jdbc, serverUrl, realmName, true);
    }

    public static Ids incident(JdbcClient jdbc, String serverUrl, String realmName, boolean clearFirst) {
        if (clearFirst) {
            clear(jdbc);
        }
        long realm = id(jdbc.sql("INSERT INTO realm (server_url, name, created_at) VALUES (:url, :name, :at)")
                .param("url", serverUrl).param("name", realmName).param("at", at(T0)));
        CanonicalSnapshot pristine = CanonicalSnapshot.of(CanonicalJson.parse(PRISTINE));
        CanonicalSnapshot broken = CanonicalSnapshot.of(CanonicalJson.parse(BROKEN));
        long first = snapshot(jdbc, realm, T0, pristine);
        long second = snapshot(jdbc, realm, T0.plusSeconds(158), broken);
        checkRun(jdbc, realm, T0, "changed", first);
        checkRun(jdbc, realm, T0.plusSeconds(158), "changed", second);
        long change = id(jdbc.sql("""
                        INSERT INTO change (realm_id, previous_snapshot_id, new_snapshot_id, detected_at, analyzed_at,
                            admin_events, analysis_attempts)
                        VALUES (:realm, :previous, :next, :at, :at, 'read', 0)""")
                .param("realm", realm).param("previous", first).param("next", second).param("at", at(T0.plusSeconds(158))));
        long mappingItem = item(jdbc, change, 1, "added", INCIDENT_SENTENCE);
        long roleItem = item(jdbc, change, 2, "added", "Realm role SALES_MANAGER was created");
        long hostileItem = item(jdbc, change, 3, "changed", "Protocol mapper " + HOSTILE + " of client 'shop-web' was changed");
        long event = id(jdbc.sql("""
                        INSERT INTO change_event (change_id, event_id, event_time, operation_type, resource_type,
                            resource_path, auth_realm_id, auth_client_id, auth_user_id, auth_ip_address)
                        VALUES (:change, 'e-1', :at, 'CREATE', 'REALM_SCOPE_MAPPING', 'client-scopes/roles-id/scope-mappings/realm',
                            'master-realm-id', 'admin-cli-id', :user, :ip)""")
                .param("change", change).param("at", at(T0.plusSeconds(150))).param("user", ADMIN_USER_ID)
                .param("ip", ADMIN_IP));
        jdbc.sql("INSERT INTO change_item_event (change_item_id, change_event_id) VALUES (:item, :event)")
                .param("item", mappingItem).param("event", event).update();
        long danger = problem(jdbc, realm, "scope-mapping", "clientScope:roles|realmRole:SALES_MANAGER", "danger",
                DANGER_TITLE, change, second, null, T0.plusSeconds(158));
        link(jdbc, danger, mappingItem);
        long warning = problem(jdbc, realm, "protocol-mapper", "client:shop-web|mapper:hostile", "warning",
                "Protocol mapper " + HOSTILE + " was changed", change, second, null, T0.plusSeconds(158));
        link(jdbc, warning, hostileItem);
        long run = id(jdbc.sql("""
                        INSERT INTO canary_run (realm_id, client_id, started_at, finished_at, trigger_kind, outcome,
                            likely_change_id)
                        VALUES (:realm, 'canarealm-canary', :start, :end, 'after-change', 'failed', :change)""")
                .param("realm", realm).param("start", at(T0.plusSeconds(160))).param("end", at(T0.plusSeconds(160).plusMillis(35)))
                .param("change", change));
        int seq = 0;
        for (String sentence : List.of("realm_access is missing from the token",
                "realm role canarealm-canary-role is missing from the token")) {
            jdbc.sql("INSERT INTO canary_failure (canary_run_id, seq, expectation, sentence) VALUES (:run, :seq, 'x', :s)")
                    .param("run", run).param("seq", ++seq).param("s", sentence).update();
        }
        long canary = problem(jdbc, realm, "token-canary", "canary:canarealm-canary", "danger",
                "Token canary failed for client 'canarealm-canary': realm_access is missing from the token (and 1 more)",
                null, null, run, T0.plusSeconds(160));
        long notification = id(jdbc.sql("""
                        INSERT INTO notification (problem_id, kind, channel, status, attempts, next_attempt_at, last_attempt_at,
                            subject, body, created_at, sent_at)
                        VALUES (:problem, 'opened', 'mail', 'sent', 1, :at, :at, :subject, :body, :at, :at)""")
                .param("problem", danger).param("at", at(T0.plusSeconds(170)))
                .param("subject", "DANGER realm " + realmName + ": " + DANGER_TITLE)
                .param("body", "DANGER: " + DANGER_TITLE + "\n\nWhy it matters\n" + WHY + "\n"));
        return new Ids(realm, change, danger, warning, canary, run, notification);
    }

    private static long snapshot(JdbcClient jdbc, long realm, Instant capturedAt, CanonicalSnapshot snapshot) {
        return id(jdbc.sql("INSERT INTO snapshot (realm_id, captured_at, hash, content) VALUES (:realm, :at, :hash, :content)")
                .param("realm", realm).param("at", at(capturedAt)).param("hash", snapshot.hash())
                .param("content", snapshot.json()));
    }

    private static void checkRun(JdbcClient jdbc, long realm, Instant startedAt, String outcome, long snapshot) {
        jdbc.sql("""
                        INSERT INTO check_run (realm_id, started_at, finished_at, outcome, snapshot_id)
                        VALUES (:realm, :start, :end, :outcome, :snapshot)""")
                .param("realm", realm).param("start", at(startedAt)).param("end", at(startedAt.plusMillis(700)))
                .param("outcome", outcome).param("snapshot", snapshot).update();
    }

    private static long item(JdbcClient jdbc, long change, int seq, String operation, String sentence) {
        return id(jdbc.sql("""
                        INSERT INTO change_item (change_id, seq, category, operation, item_path, sentence, who_status)
                        VALUES (:change, :seq, 'realm', :operation, '/x', :sentence, 'found')""")
                .param("change", change).param("seq", seq).param("operation", operation).param("sentence", sentence));
    }

    private static long problem(JdbcClient jdbc, long realm, String rule, String subject, String severity, String title,
            Long change, Long snapshot, Long run, Instant openedAt) {
        return id(jdbc.sql("""
                        INSERT INTO problem (realm_id, rule_id, subject_key, severity, title, explanation, suggested_fix,
                            resolve_data, state, open_marker, opened_change_id, opened_snapshot_id, opened_canary_run_id, opened_at)
                        VALUES (:realm, :rule, :subject, :severity, :title, :why, :fix, '{}', 'open', 1, :change, :snapshot,
                            :run, :at)""")
                .param("realm", realm).param("rule", rule).param("subject", subject).param("severity", severity)
                .param("title", title).param("why", WHY).param("fix", FIX).param("change", change, Types.BIGINT)
                .param("snapshot", snapshot, Types.BIGINT).param("run", run, Types.BIGINT).param("at", at(openedAt)));
    }

    private static void link(JdbcClient jdbc, long problem, long item) {
        jdbc.sql("INSERT INTO problem_change_item (problem_id, change_item_id) VALUES (:problem, :item)")
                .param("problem", problem).param("item", item).update();
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static long id(JdbcClient.StatementSpec statement) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        statement.update(keys, "id");
        return keys.getKey().longValue();
    }
}
