// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.Json.array;
import static com.canarealm.core.snapshot.Json.json;
import static com.canarealm.core.snapshot.Json.object;
import static com.canarealm.core.snapshot.Json.resource;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class RealmNormalizerTest {

    private static final String KNOWN_SECRET = "reader-secret-value-1234";

    private static final List<String> IDS = List.of(
            "r-uuid", "dr-uuid", "c-api", "c-web", "r-read", "m1", "m2", "m3", "f-browser", "f-forms", "s-roles",
            "s-offline", "s-basic", "r-offline", "r-customer", "e1", "e2", "e3", "cfg-1", "k1", "k2", "ldap1", "m-user",
            "idp-uuid", "im1");

    private static final List<String> ORDERED = List.of("executions", "otpSupportedApplications", "tier");

    private final RealmNormalizer normalizer = new RealmNormalizer(new SecretMasker(List.of(KNOWN_SECRET)));

    private static ObjectNode base() {
        return object("""
                {
                  'realm': {'id': 'r-uuid', 'realm': 'shop', 'accessTokenLifespan': 300,
                            'eventsListeners': ['jboss-logging', 'email'], 'otpSupportedApplications': ['b', 'a'],
                            'defaultRole': {'id': 'dr-uuid', 'name': 'default-roles-shop', 'composite': true,
                                            'clientRole': false, 'containerId': 'r-uuid'}},
                  'clients': [
                    {'id': 'c-api', 'clientId': 'shop-api', 'secret': '**********', 'access': {'view': true},
                     'redirectUris': [], 'defaultClientScopes': ['roles', 'basic'], 'optionalClientScopes': [],
                     'scopeMappings': {},
                     'roles': [{'id': 'r-read', 'name': 'orders:read', 'composite': false, 'clientRole': true,
                                'containerId': 'c-api', 'attributes': {}}]},
                    {'id': 'c-web', 'clientId': 'shop-web', 'redirectUris': ['http://z.example/*', 'http://a.example/*'],
                     'webOrigins': ['http://z.example', 'http://a.example'],
                     'attributes': {'post.logout.redirect.uris': 'http://z.example/*##http://a.example/*'},
                     'defaultClientScopes': ['web-origins', 'roles'], 'optionalClientScopes': ['phone', 'address'],
                     'protocolMappers': [
                       {'id': 'm1', 'name': 'zeta', 'protocolMapper': 'oidc-hardcoded-claim-mapper', 'config': {'claim.name': 'z'}},
                       {'id': 'm2', 'name': 'alpha', 'protocolMapper': 'oidc-hardcoded-claim-mapper', 'config': {'claim.name': 'a'}}],
                     'authenticationFlowBindingOverrides': {'browser': 'f-browser'},
                     'scopeMappings': {'clientMappings': {'shop-api': {'id': 'c-api', 'client': 'shop-api',
                                       'mappings': [{'id': 'r-read', 'name': 'orders:read'}]}}},
                     'roles': []}
                  ],
                  'clientScopes': [
                    {'id': 's-roles', 'name': 'roles', 'protocol': 'openid-connect',
                     'attributes': {'include.in.token.scope': 'false'},
                     'protocolMappers': [{'id': 'm3', 'name': 'realm roles',
                                          'protocolMapper': 'oidc-usermodel-realm-role-mapper', 'config': {}}],
                     'scopeMappings': {}},
                    {'id': 's-offline', 'name': 'offline_access', 'protocol': 'openid-connect', 'attributes': {},
                     'scopeMappings': {'realmMappings': [{'id': 'r-offline', 'name': 'offline_access',
                                       'clientRole': false, 'containerId': 'r-uuid'}]}}
                  ],
                  'defaultClientScopes': [{'id': 's-roles', 'name': 'roles'}, {'id': 's-basic', 'name': 'basic'}],
                  'optionalClientScopes': [{'id': 's-offline', 'name': 'offline_access'}],
                  'roles': [
                    {'id': 'r-customer', 'name': 'customer', 'composite': false, 'clientRole': false,
                     'containerId': 'r-uuid', 'attributes': {'tier': ['b', 'a']}},
                    {'id': 'dr-uuid', 'name': 'default-roles-shop', 'composite': true, 'clientRole': false,
                     'containerId': 'r-uuid', 'attributes': {},
                     'composites': [{'id': 'r-read', 'name': 'orders:read', 'clientRole': true, 'containerId': 'c-api'},
                                    {'id': 'r-offline', 'name': 'offline_access', 'clientRole': false, 'containerId': 'r-uuid'}]}
                  ],
                  'identityProviders': [
                    {'alias': 'corp-oidc', 'internalId': 'idp-uuid', 'providerId': 'oidc',
                     'config': {'clientSecret': '**********', 'clientId': 'corp'},
                     'types': ['USER_AUTHENTICATION', 'CLIENT_ASSERTION'],
                     'mappers': [{'id': 'im1', 'name': 'corp-role', 'identityProviderAlias': 'corp-oidc',
                                  'identityProviderMapper': 'hardcoded-role-idp-mapper', 'config': {'role': 'customer'}}]}
                  ],
                  'authenticationFlows': [
                    {'id': 'f-browser', 'alias': 'browser', 'providerId': 'basic-flow', 'topLevel': true, 'builtIn': true,
                     'authenticationExecutions': [
                       {'authenticator': 'auth-cookie', 'priority': 10, 'requirement': 'ALTERNATIVE'},
                       {'authenticatorFlow': true, 'flowAlias': 'forms', 'priority': 30, 'requirement': 'ALTERNATIVE'}],
                     'executions': [
                       {'id': 'e1', 'displayName': 'Cookie', 'providerId': 'auth-cookie', 'level': 0, 'index': 0,
                        'priority': 10, 'requirement': 'ALTERNATIVE'},
                       {'id': 'e2', 'displayName': 'forms', 'authenticationFlow': true, 'flowId': 'f-forms', 'level': 0,
                        'index': 1, 'priority': 30, 'requirement': 'ALTERNATIVE'},
                       {'id': 'e3', 'displayName': 'Condition - credential', 'providerId': 'conditional-credential',
                        'alias': 'browser-conditional-credential', 'authenticationConfig': 'cfg-1', 'level': 1,
                        'index': 0, 'priority': 10, 'requirement': 'REQUIRED',
                        'configuration': {'id': 'cfg-1', 'alias': 'browser-conditional-credential',
                                          'config': {'credentials': 'webauthn-passwordless'}}}]}
                  ],
                  'requiredActions': [{'alias': 'VERIFY_EMAIL', 'priority': 50, 'enabled': true},
                                      {'alias': 'CONFIGURE_TOTP', 'priority': 10, 'enabled': true}],
                  'components': [
                    {'id': 'k1', 'name': 'Allowed Client Scopes', 'providerId': 'allowed-client-templates',
                     'providerType': 'ClientRegistrationPolicy', 'parentId': 'r-uuid', 'subType': 'anonymous',
                     'config': {'allow-default-scopes': ['true']}},
                    {'id': 'k2', 'name': 'Allowed Client Scopes', 'providerId': 'allowed-client-templates',
                     'providerType': 'ClientRegistrationPolicy', 'parentId': 'r-uuid', 'subType': 'authenticated',
                     'config': {'allow-default-scopes': ['true']}},
                    {'id': 'ldap1', 'name': 'corp-ldap', 'providerId': 'ldap', 'providerType': 'UserStorageProvider',
                     'parentId': 'r-uuid', 'config': {'bindCredential': ['plain-ldap-password'], 'enabled': ['false'],
                     'objectClasses': ['person', 'inetOrgPerson']}},
                    {'id': 'm-user', 'name': 'username', 'providerId': 'user-attribute-ldap-mapper',
                     'providerType': 'LDAPStorageMapper', 'parentId': 'ldap1', 'config': {'ldap.attribute': ['uid']}}
                  ],
                  'notVisible': ['groups']
                }
                """);
    }

    private CanonicalSnapshot snapshot(JsonNode raw) {
        return CanonicalSnapshot.of(normalizer.normalize(raw));
    }

    private static ObjectNode clientScope(ObjectNode document, String name) {
        for (JsonNode scope : document.path("clientScopes")) {
            if (scope.path("name").asString().equals(name)) {
                return (ObjectNode) scope;
            }
        }
        throw new AssertionError("no client scope " + name);
    }

    private static ObjectNode incident(ObjectNode document, String roleId) {
        ((ArrayNode) document.path("roles")).insert(0, object("""
                {'id': '%s', 'name': 'SALES_MANAGER', 'composite': false, 'clientRole': false, 'containerId': 'r-uuid',
                 'attributes': {}}
                """.formatted(roleId)));
        clientScope(document, "roles").set("scopeMappings", object("""
                {'realmMappings': [{'id': '%s', 'name': 'SALES_MANAGER', 'composite': false, 'clientRole': false,
                                    'containerId': 'r-uuid'}]}
                """.formatted(roleId)));
        return document;
    }

    private static ObjectNode reversedArrays(JsonNode node) {
        JsonNode copy = node.deepCopy();
        reverse(copy, false);
        return (ObjectNode) copy;
    }

    private static void reverse(JsonNode node, boolean keepOrder) {
        if (node instanceof ObjectNode object) {
            for (String name : List.copyOf(object.propertyNames())) {
                reverse(object.get(name), keepOrder || ORDERED.contains(name));
            }
        } else if (node instanceof ArrayNode array) {
            List<JsonNode> elements = new ArrayList<>();
            array.forEach(elements::add);
            elements.forEach(element -> reverse(element, keepOrder));
            if (!keepOrder) {
                array.removeAll();
                for (int i = elements.size() - 1; i >= 0; i--) {
                    array.add(elements.get(i));
                }
            }
        }
    }

    @Test
    void theTwoMeasuredFetchesWithFlappingScopeOrderGiveTheSameSnapshot() {
        JsonNode first = resource("clients-first-fetch.json");
        JsonNode second = resource("clients-second-fetch.json");
        ObjectNode a = base();
        a.set("realm", resource("realm.json"));
        a.set("clients", first);
        ObjectNode b = base();
        b.set("realm", resource("realm.json"));
        b.set("clients", second);

        assertThat(CanonicalJson.write(second)).isNotEqualTo(CanonicalJson.write(first));
        assertThat(snapshot(b).hash()).isEqualTo(snapshot(a).hash());
    }

    @Test
    void theOrderOfSetLikeListsDoesNotMatter() {
        assertThat(snapshot(reversedArrays(base())).hash()).isEqualTo(snapshot(base()).hash());
    }

    @Test
    void identifiersOfAnotherInstallationDoNotMatter() {
        String raw = CanonicalJson.write(base());
        for (String id : IDS) {
            raw = raw.replace("\"" + id + "\"", "\"" + id + "-elsewhere\"");
        }

        assertThat(raw).doesNotContain("\"c-api\"");
        assertThat(snapshot(CanonicalJson.parse(raw)).hash()).isEqualTo(snapshot(base()).hash());
    }

    @Test
    void theIncidentChangesTheHashAndTheFixRestoresIt() {
        CanonicalSnapshot before = snapshot(base());
        CanonicalSnapshot broken = snapshot(incident(base(), "sales-1"));
        CanonicalSnapshot brokenAgain = snapshot(incident(base(), "sales-2"));
        CanonicalSnapshot fixed = snapshot(base());

        assertThat(broken.hash()).isNotEqualTo(before.hash());
        assertThat(brokenAgain.hash()).isEqualTo(broken.hash());
        assertThat(fixed.hash()).isEqualTo(before.hash());
        assertThat(normalizer.normalize(incident(base(), "sales-1")).at("/clientScopes/roles/scopeMappings"))
                .isEqualTo(json("{'realm': ['SALES_MANAGER'], 'client': {}}"));
    }

    @Test
    void clientsAreKeyedByClientIdWithoutIdsOrCallerRights() {
        ObjectNode clients = (ObjectNode) normalizer.normalize(base()).path("clients");

        assertThat(clients.propertyNames()).containsExactly("shop-api", "shop-web");
        assertThat(clients.path("shop-api").has("id")).isFalse();
        assertThat(clients.path("shop-api").has("access")).isFalse();
        assertThat(clients.path("shop-api").path("secret").stringValue()).isEqualTo(SecretMasker.MASK);
        assertThat(clients.path("shop-web").path("protocolMappers").propertyNames()).containsExactly("alpha", "zeta");
        assertThat(clients.path("shop-web").path("protocolMappers").path("zeta").has("id")).isFalse();
    }

    @Test
    void setLikeArraysAreSortedAndOrderedListsAreKept() {
        ObjectNode canonical = normalizer.normalize(base());
        JsonNode web = canonical.at("/clients/shop-web");

        assertThat(web.path("redirectUris")).isEqualTo(json("['http://a.example/*', 'http://z.example/*']"));
        assertThat(web.path("webOrigins")).isEqualTo(json("['http://a.example', 'http://z.example']"));
        assertThat(web.path("defaultClientScopes")).isEqualTo(json("['roles', 'web-origins']"));
        assertThat(web.path("optionalClientScopes")).isEqualTo(json("['address', 'phone']"));
        assertThat(web.at("/attributes/post.logout.redirect.uris").stringValue())
                .isEqualTo("http://a.example/*##http://z.example/*");
        assertThat(canonical.at("/realm/eventsListeners")).isEqualTo(json("['email', 'jboss-logging']"));
        assertThat(canonical.at("/realm/otpSupportedApplications")).isEqualTo(json("['b', 'a']"));
        assertThat(canonical.at("/roles/customer/attributes/tier")).isEqualTo(json("['b', 'a']"));
    }

    @Test
    void scopeMappingsAndCompositesBecomeRoleNames() {
        ObjectNode canonical = normalizer.normalize(base());

        assertThat(canonical.at("/clients/shop-web/scopeMappings"))
                .isEqualTo(json("{'realm': [], 'client': {'shop-api': ['orders:read']}}"));
        assertThat(canonical.at("/clients/shop-api/scopeMappings")).isEqualTo(json("{'realm': [], 'client': {}}"));
        assertThat(canonical.at("/clientScopes/offline_access/scopeMappings"))
                .isEqualTo(json("{'realm': ['offline_access'], 'client': {}}"));
        assertThat(canonical.at("/roles/default-roles-shop/composites"))
                .isEqualTo(json("{'realm': ['offline_access'], 'client': {'shop-api': ['orders:read']}}"));
        assertThat(canonical.at("/clients/shop-api/roles/orders:read").has("containerId")).isFalse();
    }

    @Test
    void aMissingListIsTheSameAsAnEmptyOne() {
        ObjectNode withEmptyLists = base();
        clientScope(withEmptyLists, "offline_access").set("protocolMappers", array("[]"));
        ObjectNode withoutMappings = base();
        clientScope(withoutMappings, "roles").remove("scopeMappings");

        assertThat(snapshot(withEmptyLists).hash()).isEqualTo(snapshot(base()).hash());
        assertThat(snapshot(withoutMappings).hash()).isEqualTo(snapshot(base()).hash());
    }

    @Test
    void flowExecutionsKeepTheirOrderAndPointToConfigsByContent() {
        ObjectNode canonical = normalizer.normalize(base());
        JsonNode executions = canonical.at("/authenticationFlows/browser/executions");

        assertThat(executions).hasSize(3);
        assertThat(executions.get(0).path("displayName").stringValue()).isEqualTo("Cookie");
        assertThat(executions.get(2).path("configuration"))
                .isEqualTo(json("{'alias': 'browser-conditional-credential', 'config': {'credentials': 'webauthn-passwordless'}}"));
        assertThat(executions.get(2).has("authenticationConfig")).isFalse();
        assertThat(executions.get(1).has("flowId")).isFalse();

        ObjectNode swapped = base();
        ArrayNode raw = (ArrayNode) swapped.at("/authenticationFlows/0/executions");
        JsonNode firstExecution = raw.remove(0);
        raw.add(firstExecution);
        assertThat(snapshot(swapped).hash()).isNotEqualTo(snapshot(base()).hash());
    }

    @Test
    void flowBindingOverridesPointToFlowAliases() {
        assertThat(normalizer.normalize(base()).at("/clients/shop-web/authenticationFlowBindingOverrides"))
                .isEqualTo(json("{'browser': 'browser'}"));
    }

    @Test
    void componentsAreKeyedByTypeNameSubTypeAndParent() {
        JsonNode components = normalizer.normalize(base()).path("components");

        assertThat(components.path("ClientRegistrationPolicy").propertyNames())
                .containsExactly("Allowed Client Scopes [anonymous]", "Allowed Client Scopes [authenticated]");
        assertThat(components.at("/LDAPStorageMapper/corp-ldap~1username/parent").stringValue()).isEqualTo("corp-ldap");
        assertThat(components.at("/UserStorageProvider/corp-ldap/config/bindCredential"))
                .isEqualTo(json("['**********']"));
        assertThat(components.at("/UserStorageProvider/corp-ldap/config/objectClasses"))
                .isEqualTo(json("['inetOrgPerson', 'person']"));
        assertThat(components.at("/UserStorageProvider/corp-ldap").has("parentId")).isFalse();
    }

    private static ObjectNode withSyncingLdap(String lastFullSync, String lastChangedSync, String changedSyncPeriod) {
        ObjectNode document = base();
        ((ArrayNode) document.path("components")).add(object("""
                {'id': 'ldap2', 'name': 'corp-ad', 'providerId': 'ldap',
                 'providerType': 'org.keycloak.storage.UserStorageProvider', 'parentId': 'r-uuid',
                 'config': {'enabled': ['true'], 'importEnabled': ['true'], 'changedSyncPeriod': ['%s'],
                            'lastSync': ['%s'], 'lastSync_FULL': ['%s'], 'lastSync_CHANGED': ['%s']}}
                """.formatted(changedSyncPeriod, lastChangedSync, lastFullSync, lastChangedSync)));
        ((ArrayNode) document.path("components")).add(object("""
                {'id': 'other1', 'name': 'custom', 'providerId': 'custom', 'providerType': 'com.example.Custom',
                 'parentId': 'r-uuid', 'config': {'lastSync': ['42']}}
                """));
        return document;
    }

    @Test
    void aUserStorageSyncDoesNotChangeTheSnapshot() {
        ObjectNode beforeSync = withSyncingLdap("1766220000", "1766223700", "300");
        ObjectNode afterChangedSync = withSyncingLdap("1766220000", "1766224000", "300");
        ObjectNode afterFullSync = withSyncingLdap("1766224300", "1766224300", "300");
        ObjectNode periodChanged = withSyncingLdap("1766220000", "1766223700", "600");

        JsonNode canonical = normalizer.normalize(beforeSync).path("components");

        assertThat(canonical.at("/org.keycloak.storage.UserStorageProvider/corp-ad/config").propertyNames())
                .containsExactlyInAnyOrder("enabled", "importEnabled", "changedSyncPeriod");
        assertThat(canonical.at("/com.example.Custom/custom/config/lastSync")).isEqualTo(json("['42']"));
        assertThat(snapshot(afterChangedSync).hash()).isEqualTo(snapshot(beforeSync).hash());
        assertThat(snapshot(afterFullSync).hash()).isEqualTo(snapshot(beforeSync).hash());
        assertThat(snapshot(periodChanged).hash()).isNotEqualTo(snapshot(beforeSync).hash());
    }

    @Test
    void registeredClusterNodesKeepOnlyTheirHostNames() {
        ObjectNode registered = base();
        ((ObjectNode) registered.at("/clients/0")).set("registeredNodes", object("{'node-b': 1766220000, 'node-a': 1766220000}"));
        ObjectNode reRegistered = base();
        ((ObjectNode) reRegistered.at("/clients/0")).set("registeredNodes", object("{'node-a': 1766224000, 'node-b': 1766224060}"));
        ObjectNode added = base();
        ((ObjectNode) added.at("/clients/0")).set("registeredNodes",
                object("{'node-a': 1766224000, 'node-b': 1766224060, 'node-c': 1766224060}"));

        assertThat(normalizer.normalize(registered).at("/clients/shop-api/registeredNodes")).isEqualTo(json("['node-a', 'node-b']"));
        assertThat(snapshot(reRegistered).hash()).isEqualTo(snapshot(registered).hash());
        assertThat(snapshot(added).hash()).isNotEqualTo(snapshot(registered).hash());
    }

    @Test
    void entriesWithTheSameKeyAreKeptInAStableOrder() {
        ObjectNode duplicated = base();
        ArrayNode components = (ArrayNode) duplicated.path("components");
        components.add(object("""
                {'id': 'k3', 'name': 'Allowed Client Scopes', 'providerType': 'ClientRegistrationPolicy',
                 'parentId': 'r-uuid', 'subType': 'anonymous', 'config': {'allow-default-scopes': ['false']}}
                """));
        ObjectNode reordered = duplicated.deepCopy();
        JsonNode moved = ((ArrayNode) reordered.path("components")).remove(0);
        ((ArrayNode) reordered.path("components")).add(moved);

        JsonNode keyed = normalizer.normalize(duplicated).at("/components/ClientRegistrationPolicy");
        assertThat(keyed.propertyNames()).contains("Allowed Client Scopes [anonymous]", "Allowed Client Scopes [anonymous] #2");
        assertThat(snapshot(reordered).hash()).isEqualTo(snapshot(duplicated).hash());
    }

    @Test
    void identityProvidersAreKeyedByAliasAndTheirMappersByName() {
        JsonNode provider = normalizer.normalize(base()).at("/identityProviders/corp-oidc");

        assertThat(provider.has("internalId")).isFalse();
        assertThat(provider.at("/config/clientSecret").stringValue()).isEqualTo(SecretMasker.MASK);
        assertThat(provider.path("types")).isEqualTo(json("['CLIENT_ASSERTION', 'USER_AUTHENTICATION']"));
        assertThat(provider.at("/mappers/corp-role")).isEqualTo(json(
                "{'name': 'corp-role', 'identityProviderMapper': 'hardcoded-role-idp-mapper', 'config': {'role': 'customer'}}"));
    }

    @Test
    void theRealmSettingsLoseOnlyTheirIds() {
        JsonNode raw = resource("realm.json");
        ObjectNode document = base();
        document.set("realm", raw);

        JsonNode realm = normalizer.normalize(document).path("realm");

        assertThat(realm.has("id")).isFalse();
        assertThat(realm.path("defaultRole")).isEqualTo(json(
                "{'name': 'default-roles-shop', 'description': '${role_default-roles}', 'composite': true, 'clientRole': false}"));
        assertThat(realm.size()).isEqualTo(raw.size() - 1);
        assertThat(realm.path("accessTokenLifespan").asInt()).isEqualTo(300);
    }

    @Test
    void groupsAreKeyedByPathWhenVisible() {
        ObjectNode document = base();
        document.set("notVisible", array("[]"));
        document.set("groups", array("""
                [{'id': 'g2', 'name': 'b', 'path': '/a/b', 'parentId': 'g1', 'subGroupCount': 0, 'subGroups': [],
                  'realmRoles': ['z', 'y'], 'clientRoles': {'shop-api': ['orders:write', 'orders:read']}},
                 {'id': 'g1', 'name': 'a', 'path': '/a', 'subGroupCount': 1, 'subGroups': [], 'access': {'view': true}}]
                """));
        document.set("defaultGroups", array("[{'id': 'g2', 'name': 'b', 'path': '/a/b'}]"));

        ObjectNode canonical = normalizer.normalize(document);

        assertThat(canonical.path("groups").propertyNames()).containsExactly("/a", "/a/b");
        assertThat(canonical.at("/groups/~1a~1b")).isEqualTo(json("""
                {'name': 'b', 'path': '/a/b', 'realmRoles': ['y', 'z'],
                 'clientRoles': {'shop-api': ['orders:read', 'orders:write']}}
                """));
        assertThat(canonical.path("defaultGroups")).isEqualTo(json("['/a/b']"));
        assertThat(canonical.path("notVisible")).isEqualTo(json("[]"));
    }

    @Test
    void sectionsThatAreNotVisibleAreListedAndLeftOut() {
        ObjectNode canonical = normalizer.normalize(base());

        assertThat(canonical.path("notVisible")).isEqualTo(json("['groups']"));
        assertThat(canonical.has("groups")).isFalse();
        assertThat(canonical.path("format").asInt()).isEqualTo(RealmNormalizer.FORMAT_VERSION);
    }

    @Test
    void noSecretSurvives() {
        ObjectNode document = base();
        ((ObjectNode) document.path("realm")).set("smtpServer", object("{'password': 'smtp-plain', 'host': 'mail'}"));
        ((ObjectNode) document.at("/clients/0")).put("description", "uses " + KNOWN_SECRET);

        String json = snapshot(document).json();

        assertThat(json).doesNotContain("smtp-plain", "plain-ldap-password", KNOWN_SECRET);
        assertThat(json).contains("\"bindCredential\":[\"**********\"]", "\"password\":\"**********\"");
    }

    @Test
    void doesNotChangeItsInput() {
        ObjectNode raw = base();
        String before = CanonicalJson.write(raw);

        normalizer.normalize(raw);

        assertThat(CanonicalJson.write(raw)).isEqualTo(before);
    }

    @Test
    void theResourceIndexMapsEveryIdToItsCanonicalPath() {
        ObjectNode raw = base();
        ResourceIndex index = normalizer.index(raw);
        ObjectNode canonical = normalizer.normalize(raw);

        assertThat(index.realmId()).contains("r-uuid");
        assertThat(index.path("c-web")).contains(List.of("clients", "shop-web"));
        assertThat(index.path("r-read")).contains(List.of("clients", "shop-api", "roles", "orders:read"));
        assertThat(index.path("m2")).contains(List.of("clients", "shop-web", "protocolMappers", "alpha"));
        assertThat(index.path("s-roles")).contains(List.of("clientScopes", "roles"));
        assertThat(index.path("m3")).contains(List.of("clientScopes", "roles", "protocolMappers", "realm roles"));
        assertThat(index.path("r-customer")).contains(List.of("roles", "customer"));
        assertThat(index.path("f-browser")).contains(List.of("authenticationFlows", "browser"));
        assertThat(index.path("e2")).contains(List.of("authenticationFlows", "browser", "executions", "1"));
        assertThat(index.path("cfg-1")).contains(List.of("authenticationFlows", "browser", "executions", "2", "configuration"));
        assertThat(index.path("m-user")).contains(List.of("components", "LDAPStorageMapper", "corp-ldap/username"));
        assertThat(index.path("idp-uuid")).contains(List.of("identityProviders", "corp-oidc"));
        assertThat(index.path("im1")).contains(List.of("identityProviders", "corp-oidc", "mappers", "corp-role"));
        assertThat(index.name("c-api", "clients")).contains("shop-api");
        assertThat(index.name("m3", "clients")).isEmpty();
        assertThat(index.path(null)).isEmpty();
        for (List<String> path : index.paths().values()) {
            assertThat(CanonicalPath.at(canonical, path).isMissingNode()).as("%s", path).isFalse();
        }
    }

    @Test
    void anOlderIndexFillsTheGapsOfANewerOne() {
        ResourceIndex newer = new ResourceIndex(Map.of("a", List.of("clients", "new")));
        ResourceIndex older = new ResourceIndex(Map.of("a", List.of("clients", "old"), "b", List.of("roles", "x")));

        ResourceIndex merged = newer.withFallback(older);

        assertThat(merged.path("a")).contains(List.of("clients", "new"));
        assertThat(merged.path("b")).contains(List.of("roles", "x"));
        assertThat(merged.size()).isEqualTo(2);
        assertThat(merged).hasToString("ResourceIndex[2 resources]").isEqualTo(newer.withFallback(older));
        assertThat(ResourceIndex.empty().realmId()).isEmpty();
    }

    @Test
    void theIndexIsNotPartOfTheSnapshot() {
        assertThat(CanonicalJson.write(normalizer.normalize(base()))).doesNotContain("c-web", "m3", "r-uuid", "idp-uuid");
    }
}
