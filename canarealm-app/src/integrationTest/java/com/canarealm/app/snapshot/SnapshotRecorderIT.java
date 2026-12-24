// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.KeycloakTestImage;
import com.canarealm.app.check.CheckRunner;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CheckOutcome;
import com.canarealm.core.snapshot.CheckResult;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotStore;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.images.PullPolicy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:snapshot-recorder-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local")
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
class SnapshotRecorderIT {

    private static final String INCIDENT_ROLE = "SALES_MANAGER";
    private static final String INCIDENT_SCOPE = "roles";

    @Container
    static final KeycloakContainer KEYCLOAK = new KeycloakContainer(KeycloakTestImage.name())
            .withCopyFileToContainer(MountableFile.forHostPath(labRealmFile()), "/opt/keycloak/data/import/shop-realm.json")
            .withImagePullPolicy(PullPolicy.defaultPolicy())
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(1536L * 1024 * 1024))
            .withRamPercentage(25, 50);

    @DynamicPropertySource
    static void keycloakUrl(DynamicPropertyRegistry registry) {
        registry.add("canarealm.keycloak.url", KEYCLOAK::getAuthServerUrl);
    }

    @Autowired
    private SnapshotRecorder recorder;

    @Autowired
    private SnapshotStore store;

    @Autowired
    private KeycloakTarget target;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private CheckRunner runner;

    @Test
    void aSnapshotIsSavedOnlyWhenTheRealmReallyChanges(CapturedOutput output) throws IOException {
        KeycloakAdmin admin = new KeycloakAdmin(KEYCLOAK.getAuthServerUrl(), "shop",
                KEYCLOAK.getAdminUsername(), KEYCLOAK.getAdminPassword());

        CheckResult first = check();
        assertThat(first.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(first.firstSnapshot()).isTrue();
        assertCounts(1, 0);

        CheckResult second = check();
        assertThat(second.outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(second.snapshotId()).isEqualTo(first.snapshotId());
        assertCounts(1, 0);

        admin.breakTokens(INCIDENT_ROLE, INCIDENT_SCOPE);
        CheckResult broken = check();
        assertThat(broken.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(broken.previousSnapshotId()).isEqualTo(first.snapshotId());
        assertCounts(2, 1);
        assertThat(jdbc.sql("SELECT previous_snapshot_id, new_snapshot_id FROM change").query().singleRow())
                .containsEntry("previous_snapshot_id", first.snapshotId())
                .containsEntry("new_snapshot_id", broken.snapshotId());
        assertThat(content(first).at("/clientScopes/roles/scopeMappings/realm")).isEmpty();
        assertThat(content(broken).at("/clientScopes/roles/scopeMappings/realm").get(0).stringValue())
                .isEqualTo(INCIDENT_ROLE);
        assertThat(content(broken).at("/roles").has(INCIDENT_ROLE)).isTrue();
        assertMatchesPartialExport(admin, content(broken));

        CheckResult stillBroken = check();
        assertThat(stillBroken.outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertCounts(2, 1);

        admin.fixTokens(INCIDENT_ROLE, INCIDENT_SCOPE);
        CheckResult fixed = check();
        assertThat(fixed.outcome()).isEqualTo(CheckOutcome.CHANGED);
        assertThat(fixed.hash()).isEqualTo(first.hash());
        assertCounts(3, 2);

        runner.run();
        assertCounts(3, 2);
        assertThat(output).containsPattern("Check 6 of realm 'shop': unchanged, snapshot " + fixed.snapshotId());

        assertThat(jdbc.sql("SELECT outcome FROM check_run ORDER BY id").query(String.class).list())
                .containsExactly("changed", "unchanged", "changed", "unchanged", "changed", "unchanged");

        JsonNode canonical = content(first);
        assertThat(canonical.path("notVisible")).extracting(JsonNode::stringValue).containsExactly("groups");
        assertThat(canonical.path("clients").propertyNames())
                .contains("shop-web", "shop-api", "canarealm-reader", "canarealm-canary", "realm-management");
        assertThat(canonical.at("/clientScopes/offline_access/scopeMappings/realm").get(0).stringValue())
                .isEqualTo("offline_access");
        assertThat(canonical.at("/realm/accessTokenLifespan").asInt()).isEqualTo(300);
        assertThat(canonical.at("/authenticationFlows/browser/executions").size()).isGreaterThan(5);

        List<String> secrets = labSecrets();
        assertThat(secrets).contains(target.reader().clientSecret(), target.canary().clientSecret());
        for (String content : jdbc.sql("SELECT content FROM snapshot").query(String.class).list()) {
            assertThat(content).doesNotContain(secrets);
        }
        assertThat(output.getAll()).doesNotContain(target.reader().clientSecret(), target.canary().clientSecret());
    }

    private CheckResult check() {
        CheckResult result = recorder.check().orElseThrow();
        assertThat(result.errorMessage()).isNull();
        return result;
    }

    private void assertCounts(long snapshots, long changes) {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM snapshot").query(Long.class).single()).isEqualTo(snapshots);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM change").query(Long.class).single()).isEqualTo(changes);
    }

    private JsonNode content(CheckResult result) {
        return CanonicalJson.parse(store.snapshotContent(result.snapshotId()).orElseThrow());
    }

    private static void assertMatchesPartialExport(KeycloakAdmin admin, JsonNode canonical) {
        JsonNode export = admin.post("/partial-export?exportClients=true&exportGroupsAndRoles=true", "", 200);

        Map<String, Set<String>> exported = new TreeMap<>();
        for (JsonNode mapping : export.path("scopeMappings")) {
            String owner = mapping.has("clientScope") ? "scope " + mapping.path("clientScope").asString()
                    : "client " + mapping.path("client").asString();
            mapping.path("roles").forEach(role -> exported.computeIfAbsent(owner, k -> new TreeSet<>()).add(role.asString()));
        }
        for (Map.Entry<String, JsonNode> roleOwner : export.path("clientScopeMappings").properties()) {
            for (JsonNode mapping : roleOwner.getValue()) {
                String owner = mapping.has("clientScope") ? "scope " + mapping.path("clientScope").asString()
                        : "client " + mapping.path("client").asString();
                mapping.path("roles").forEach(role -> exported.computeIfAbsent(owner, k -> new TreeSet<>())
                        .add(roleOwner.getKey() + "/" + role.asString()));
            }
        }

        Map<String, Set<String>> collected = new TreeMap<>();
        collectMappings(canonical.path("clientScopes"), "scope ", collected);
        collectMappings(canonical.path("clients"), "client ", collected);

        assertThat(collected).isEqualTo(exported).containsKey("scope roles");
        assertThat(collected.get("scope roles")).containsExactly(INCIDENT_ROLE);

        assertThat(canonical.path("clients").propertyNames()).containsExactlyInAnyOrderElementsOf(
                names(export.path("clients"), "clientId"));
        assertThat(canonical.path("clientScopes").propertyNames()).containsExactlyInAnyOrderElementsOf(
                names(export.path("clientScopes"), "name"));
        assertThat(canonical.path("roles").propertyNames()).containsExactlyInAnyOrderElementsOf(
                names(export.at("/roles/realm"), "name"));
        assertThat(canonical.path("requiredActions").propertyNames()).containsExactlyInAnyOrderElementsOf(
                names(export.path("requiredActions"), "alias"));
        List<String> exportedTopLevelFlows = new ArrayList<>();
        for (JsonNode flow : export.path("authenticationFlows")) {
            if (flow.path("topLevel").asBoolean()) {
                exportedTopLevelFlows.add(flow.path("alias").asString());
            }
        }
        exportedTopLevelFlows.remove("saml ecp");
        assertThat(canonical.path("authenticationFlows").propertyNames())
                .containsExactlyInAnyOrderElementsOf(exportedTopLevelFlows);
        for (JsonNode client : export.path("clients")) {
            String clientId = client.path("clientId").asString();
            JsonNode collectedClient = canonical.at("/clients").path(clientId);
            assertThat(collectedClient.path("roles").propertyNames())
                    .as("roles of client %s", clientId)
                    .containsExactlyInAnyOrderElementsOf(names(export.at("/roles/client").path(clientId), "name"));
            assertThat(strings(collectedClient.path("defaultClientScopes"))).as("default scopes of client %s", clientId)
                    .isEqualTo(strings(client.path("defaultClientScopes")));
            assertThat(strings(collectedClient.path("optionalClientScopes"))).as("optional scopes of client %s", clientId)
                    .isEqualTo(strings(client.path("optionalClientScopes")));
        }
        assertThat(strings(canonical.at("/realmDefaultClientScopes/default")))
                .isEqualTo(strings(export.path("defaultDefaultClientScopes"))).isNotEmpty();
        assertThat(strings(canonical.at("/realmDefaultClientScopes/optional")))
                .isEqualTo(strings(export.path("defaultOptionalClientScopes"))).isNotEmpty();

        for (JsonNode role : export.at("/roles/realm")) {
            String name = role.path("name").asString();
            assertThat(compositeNames(canonical.path("roles").path(name).path("composites")))
                    .as("composites of realm role %s", name)
                    .isEqualTo(compositeNames(role.path("composites")));
        }
        for (Map.Entry<String, JsonNode> client : export.at("/roles/client").properties()) {
            for (JsonNode role : client.getValue()) {
                String name = role.path("name").asString();
                assertThat(compositeNames(canonical.at("/clients").path(client.getKey()).path("roles").path(name)
                        .path("composites")))
                        .as("composites of client role %s/%s", client.getKey(), name)
                        .isEqualTo(compositeNames(role.path("composites")));
            }
        }
        assertThat(compositeNames(canonical.at("/roles/default-roles-shop/composites"))).contains("offline_access");
        assertThat(compositeNames(canonical.at("/clients/realm-management/roles/realm-admin/composites")))
                .contains("realm-management/view-realm");
    }

    private static Set<String> compositeNames(JsonNode composites) {
        Set<String> names = new TreeSet<>();
        composites.path("realm").forEach(role -> names.add(role.asString()));
        for (Map.Entry<String, JsonNode> client : composites.path("client").properties()) {
            client.getValue().forEach(role -> names.add(client.getKey() + "/" + role.asString()));
        }
        return names;
    }

    private static Set<String> strings(JsonNode values) {
        Set<String> strings = new TreeSet<>();
        values.forEach(value -> strings.add(value.asString()));
        return strings;
    }

    private static void collectMappings(JsonNode owners, String prefix, Map<String, Set<String>> into) {
        for (Map.Entry<String, JsonNode> owner : owners.properties()) {
            JsonNode mappings = owner.getValue().path("scopeMappings");
            Set<String> roles = new TreeSet<>();
            mappings.path("realm").forEach(role -> roles.add(role.asString()));
            for (Map.Entry<String, JsonNode> client : mappings.path("client").properties()) {
                client.getValue().forEach(role -> roles.add(client.getKey() + "/" + role.asString()));
            }
            if (!roles.isEmpty()) {
                into.put(prefix + owner.getKey(), roles);
            }
        }
    }

    private static List<String> names(JsonNode items, String field) {
        List<String> names = new ArrayList<>();
        items.forEach(item -> names.add(item.path(field).asString()));
        return names;
    }

    private static List<String> labSecrets() throws IOException {
        JsonNode realm = CanonicalJson.parse(Files.readString(labRealmFile()));
        List<String> secrets = new ArrayList<>();
        secrets.addAll(realm.findValuesAsString("secret"));
        secrets.addAll(realm.findValuesAsString("value"));
        return secrets;
    }

    static Path labRealmFile() {
        String file = System.getProperty("canarealm.lab-realm-file");
        if (file == null || !Files.isRegularFile(Path.of(file))) {
            throw new IllegalStateException("system property canarealm.lab-realm-file must point to shop-realm.json"
                    + " (set by the integrationTest task)");
        }
        return Path.of(file);
    }
}
