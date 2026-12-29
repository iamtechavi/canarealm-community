// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.Json.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.keycloak.IncompleteRealmReadException;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakApiException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class RealmCollectorTest {

    private static final int PAGE_SIZE = 2;

    private static FakeAdminApi keycloak() {
        return new FakeAdminApi()
                .answer("GET /", "{'id': 'r', 'realm': 'shop', 'accessTokenLifespan': 300}")
                .pages("GET /clients", PAGE_SIZE,
                        "[{'id': 'c1', 'clientId': 'a'}, {'id': 'c2', 'clientId': 'b'}, {'id': 'c3', 'clientId': 'c'}]")
                .answer("GET /clients/c1/scope-mappings", "{}")
                .answer("GET /clients/c2/scope-mappings", "{'realmMappings': [{'id': 'rr1', 'name': 'r1'}]}")
                .answer("GET /clients/c3/scope-mappings", "{}")
                .pages("GET /clients/c1/roles?briefRepresentation=false", PAGE_SIZE,
                        "[{'id': 'cr1', 'name': 'x', 'composite': true}, {'id': 'cr2', 'name': 'y', 'composite': false}]")
                .pages("GET /clients/c2/roles?briefRepresentation=false", PAGE_SIZE, "[]")
                .pages("GET /clients/c3/roles?briefRepresentation=false", PAGE_SIZE, "[]")
                .answer("GET /roles-by-id/cr1/composites", "[{'id': 'rr1', 'name': 'r1', 'clientRole': false}]")
                .answer("GET /client-scopes", "[{'id': 's1', 'name': 'roles'}]")
                .answer("GET /client-scopes/s1/scope-mappings", "{}")
                .answer("GET /default-default-client-scopes", "[{'id': 's1', 'name': 'roles'}]")
                .answer("GET /default-optional-client-scopes", "[]")
                .pages("GET /roles?briefRepresentation=false", PAGE_SIZE, "[{'id': 'rr1', 'name': 'r1', 'composite': false}]")
                .deny("/groups")
                .pages("GET /identity-provider/instances", PAGE_SIZE,
                        "[{'alias': 'a', 'internalId': 'i1'}, {'alias': 'b', 'internalId': 'i2'}, {'alias': 'c', 'internalId': 'i3'}]")
                .answer("GET /identity-provider/instances/a/mappers", "[{'id': 'm1', 'name': 'role'}]")
                .answer("GET /identity-provider/instances/b/mappers", "[]")
                .answer("GET /identity-provider/instances/c/mappers", "[]")
                .answer("GET /authentication/flows", "[{'id': 'f1', 'alias': 'direct grant'}]")
                .answer("GET /authentication/flows/direct%20grant/executions",
                        "[{'id': 'e1', 'authenticationConfig': 'cfg1'}, {'id': 'e2'}]")
                .answer("GET /authentication/config/cfg1", "{'id': 'cfg1', 'alias': 'x', 'config': {}}")
                .answer("GET /authentication/required-actions", "[{'alias': 'VERIFY_EMAIL'}]")
                .answer("GET /components", "[{'id': 'k1', 'name': 'rsa-generated'}]");
    }

    private static ObjectNode collect(FakeAdminApi api) {
        return new RealmCollector(api, PAGE_SIZE).collect();
    }

    @Test
    void collectsEverySectionIntoOneDocument() {
        ObjectNode document = collect(keycloak());

        assertThat(document.propertyNames()).containsExactly("realm", "clients", "clientScopes", "defaultClientScopes",
                "optionalClientScopes", "roles", "identityProviders", "authenticationFlows", "requiredActions",
                "components", "notVisible");
        assertThat(document.path("clients")).hasSize(3);
        assertThat(document.at("/clients/1/scopeMappings/realmMappings/0/name").stringValue()).isEqualTo("r1");
        assertThat(document.at("/clients/0/roles/0/composites")).isEqualTo(json("[{'id': 'rr1', 'name': 'r1', 'clientRole': false}]"));
        assertThat(document.at("/clients/0/roles/1").has("composites")).isFalse();
        assertThat(document.at("/clientScopes/0/scopeMappings")).isEqualTo(json("{}"));
        assertThat(document.path("identityProviders")).hasSize(3);
        assertThat(document.at("/identityProviders/0/mappers/0/name").stringValue()).isEqualTo("role");
        assertThat(document.at("/authenticationFlows/0/executions/0/configuration/alias").stringValue()).isEqualTo("x");
        assertThat(document.at("/authenticationFlows/0/executions/1").has("configuration")).isFalse();
        assertThat(document.path("notVisible")).isEqualTo(json("['groups']"));
    }

    @Test
    void readsListsPageByPageUntilAShortPage() {
        FakeAdminApi api = keycloak();

        collect(api);

        assertThat(api.requests()).contains(
                "GET /identity-provider/instances?first=0&max=2",
                "GET /identity-provider/instances?first=2&max=2",
                "GET /clients?first=0&max=2",
                "GET /clients?first=2&max=2");
        assertThat(api.requests()).doesNotContain("GET /identity-provider/instances?first=4&max=2", "GET /clients?first=4&max=2");
    }

    @Test
    void takesEverythingAtOnceWhenTheServerIgnoresMax() {
        FakeAdminApi api = keycloak().answer("GET /roles?briefRepresentation=false&first=0&max=2",
                "[{'id': 'rr1', 'name': 'r1'}, {'id': 'rr2', 'name': 'r2'}, {'id': 'rr3', 'name': 'r3'}]");

        ObjectNode document = collect(api);

        assertThat(document.path("roles")).hasSize(3);
        assertThat(api.requests()).filteredOn(request -> request.startsWith("GET /roles?")).hasSize(1);
    }

    @Test
    void failsInsteadOfCuttingTheListWhenTheServerIgnoresFirst() {
        String firstPage = "[{'id': 'rr1', 'name': 'r1'}, {'id': 'rr2', 'name': 'r2'}]";
        FakeAdminApi api = keycloak()
                .answer("GET /roles?briefRepresentation=false&first=0&max=2", firstPage)
                .answer("GET /roles?briefRepresentation=false&first=2&max=2", firstPage);

        assertThatThrownBy(() -> collect(api))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("GET /roles?briefRepresentation=false returned the same 2 items again for first=2")
                .hasMessageContaining("ignore 'first'");
    }

    @Test
    void anOptionalSectionThatCannotBeReadCompletelyFailsTheRead() {
        String firstPage = "[{'alias': 'a', 'internalId': 'i1'}, {'alias': 'b', 'internalId': 'i2'}]";
        FakeAdminApi api = keycloak()
                .answer("GET /identity-provider/instances?first=0&max=2", firstPage)
                .answer("GET /identity-provider/instances?first=2&max=2", firstPage);

        assertThatThrownBy(() -> collect(api))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("GET /identity-provider/instances returned the same 2 items again");
    }

    @Test
    void encodesPathSegmentsSuchAsFlowAliases() {
        FakeAdminApi api = keycloak();

        collect(api);

        assertThat(api.requests()).contains("GET /authentication/flows/direct%20grant/executions");
    }

    @Test
    void anOptionalSectionThatIsDeniedIsMarkedNotVisible() {
        ObjectNode document = collect(keycloak().deny("/identity-provider/instances").deny("/components"));

        assertThat(document.has("identityProviders")).isFalse();
        assertThat(document.has("components")).isFalse();
        assertThat(document.path("notVisible")).isEqualTo(json("['components', 'groups', 'identityProviders']"));
    }

    @Test
    void anEmptyGroupListIsOnlyTrustedWhenTheCountIsZero() {
        FakeAdminApi silent = keycloak().pages("GET /groups?briefRepresentation=false", PAGE_SIZE, "[]");
        FakeAdminApi countDenied = keycloak().pages("GET /groups?briefRepresentation=false", PAGE_SIZE, "[]")
                .deny("/groups/count");
        FakeAdminApi reallyEmpty = keycloak().pages("GET /groups?briefRepresentation=false", PAGE_SIZE, "[]")
                .answer("GET /groups/count", "{'count': 0}")
                .answer("GET /default-groups", "[]");
        silent.answer("GET /groups/count", "{'count': 1}");
        unblockGroups(silent, countDenied, reallyEmpty);

        assertThat(collect(silent).path("notVisible")).isEqualTo(json("['groups']"));
        assertThat(collect(countDenied).path("notVisible")).isEqualTo(json("['groups']"));
        ObjectNode visible = collect(reallyEmpty);
        assertThat(visible.path("notVisible")).isEqualTo(json("[]"));
        assertThat(visible.path("groups")).isEqualTo(json("[]"));
        assertThat(visible.path("defaultGroups")).isEqualTo(json("[]"));
    }

    @Test
    void readsSubGroupsWhenGroupsAreVisible() {
        FakeAdminApi api = keycloak()
                .pages("GET /groups?briefRepresentation=false", PAGE_SIZE,
                        "[{'id': 'g1', 'path': '/a', 'subGroupCount': 3}, {'id': 'g9', 'path': '/z', 'subGroupCount': 0}]")
                .pages("GET /groups/g1/children?briefRepresentation=false", PAGE_SIZE,
                        "[{'id': 'g2', 'path': '/a/b', 'subGroupCount': 0}, {'id': 'g3', 'path': '/a/c', 'subGroupCount': 0},"
                                + " {'id': 'g4', 'path': '/a/d', 'subGroupCount': 0}]")
                .answer("GET /default-groups", "[{'id': 'g2', 'path': '/a/b'}]");
        unblockGroups(api);

        ObjectNode document = collect(api);

        assertThat(document.path("groups").findValuesAsString("path")).containsExactly("/a", "/a/b", "/a/c", "/a/d", "/z");
        assertThat(document.at("/defaultGroups/0/path").stringValue()).isEqualTo("/a/b");
        assertThat(api.requests()).doesNotContain("GET /groups/g9/children?briefRepresentation=false&first=0&max=2");
    }

    @Test
    void aRequiredSectionThatIsDeniedFailsTheReadWithAHint() {
        assertThatThrownBy(() -> collect(keycloak().deny("/clients")))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("cannot read the clients")
                .hasMessageContaining("view-clients");
    }

    @Test
    void aDeniedRealmReadFailsWithAHint() {
        assertThatThrownBy(() -> collect(keycloak().deny("")))
                .isInstanceOf(KeycloakApiException.class)
                .isNotInstanceOf(KeycloakAccessDeniedException.class)
                .hasMessageContaining("cannot read the realm settings: GET / was denied (HTTP 403)")
                .hasMessageContaining("view-realm")
                .hasMessageContaining("docs/reader-permissions.md");
    }

    @Test
    void aCutDownRealmRepresentationFailsTheRead() {
        FakeAdminApi api = keycloak().answer("GET /", """
                {'realm': 'shop', 'displayName': 'Shop', 'bruteForceProtected': false, 'organizationsEnabled': false,
                 'supportedLocales': []}
                """);

        assertThatThrownBy(() -> collect(api))
                .isInstanceOf(IncompleteRealmReadException.class)
                .hasMessageContaining("only 5 fields")
                .hasMessageContaining("view-realm");
    }

    @Test
    void aReaderInTheMasterRealmIsToldTheRolesOfTheRealmClient() {
        FakeAdminApi cutDown = keycloak().answer("GET /", "{'realm': 'partners', 'displayName': 'Partners'}");
        assertThatThrownBy(() -> new RealmCollector(cutDown, RealmCollector.DEFAULT_PAGE_SIZE,
                RealmCollector.masterRealmRole("partners")).collect())
                .isInstanceOf(IncompleteRealmReadException.class)
                .hasMessageContaining("the reader client needs the role view-realm of client 'partners-realm' in realm"
                        + " master");

        FakeAdminApi noClients = keycloak().deny("/clients");
        assertThatThrownBy(() -> new RealmCollector(noClients, RealmCollector.DEFAULT_PAGE_SIZE,
                RealmCollector.masterRealmRole("partners")).collect())
                .hasMessageContaining("The reader client needs the role view-clients of client 'partners-realm' in realm"
                        + " master")
                .hasCauseInstanceOf(KeycloakAccessDeniedException.class);
        assertThat(RealmCollector.realmManagementRole("view-events")).isEqualTo("the realm-management role view-events");
    }

    @Test
    void anUnexpectedResponseShapeFailsTheRead() {
        assertThatThrownBy(() -> collect(keycloak().answer("GET /client-scopes", "{'error': 'x'}")))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessage("GET /client-scopes did not return a JSON array");
    }

    @Test
    void theCollectedDocumentCanBeNormalised() {
        JsonNode canonical = new RealmNormalizer(SecretMasker.keyNamesOnly()).normalize(collect(keycloak()));

        assertThat(canonical.path("clients").propertyNames()).containsExactly("a", "b", "c");
        assertThat(canonical.at("/clients/a/roles/x/composites")).isEqualTo(json("{'realm': ['r1'], 'client': {}}"));
        assertThat(canonical.at("/realmDefaultClientScopes")).isEqualTo(json("{'default': ['roles'], 'optional': []}"));
    }

    private static void unblockGroups(FakeAdminApi... apis) {
        for (FakeAdminApi api : apis) {
            api.allow("/groups");
        }
    }
}
