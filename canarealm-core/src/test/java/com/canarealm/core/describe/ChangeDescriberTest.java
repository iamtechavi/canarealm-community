// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.describe;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.diff.DifferenceCategory;
import com.canarealm.core.diff.DifferenceKind;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.CanonicalJson;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ChangeDescriberTest {

    private final ChangeDescriber describer = new ChangeDescriber();

    private List<ChangeItem> describe(JsonNode before, JsonNode after) {
        JsonNode previous = LabSamples.reparse(before);
        JsonNode current = LabSamples.reparse(after);
        return describer.describe(CanonicalDiff.compare(previous, current), previous, current);
    }

    private List<String> sentences(JsonNode before, JsonNode after) {
        return describe(before, after).stream().map(ChangeItem::sentence).toList();
    }

    @Test
    void theIncidentReadsAsTwoPlainSentences() {
        assertThat(sentences(LabSamples.pristine(), LabSamples.incident())).containsExactly(
                "Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'",
                "Realm role SALES_MANAGER was created");
        assertThat(sentences(LabSamples.incident(), LabSamples.pristine())).containsExactly(
                "Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles'",
                "Realm role SALES_MANAGER was deleted");
    }

    @Test
    void itemsKeepTheirPathKindAndMaskedValues() {
        List<ChangeItem> items = describe(LabSamples.pristine(), LabSamples.incident());

        assertThat(items.getFirst().pointer()).isEqualTo("/clientScopes/roles/scopeMappings/realm");
        assertThat(items.getFirst().kind()).isEqualTo(DifferenceKind.ADDED);
        assertThat(items.getFirst().category()).isEqualTo(DifferenceCategory.REALM);
        assertThat(items.getFirst().after().asString()).isEqualTo("SALES_MANAGER");
        assertThat(items.getFirst().elements()).containsExactly("SALES_MANAGER");
        assertThat(items.get(1).after().path("name").asString()).isEqualTo("SALES_MANAGER");
        assertThat(items.get(1).before()).isNull();
    }

    @Test
    void clientRoleMappingsNameTheClient() {
        assertThat(sentences(LabSamples.pristine(), LabSamples.clientRoleMapped())).containsExactly(
                "Client role orders:read of client 'shop-api' was added to the scope mapping of client scope 'roles'");
    }

    @Test
    void redirectUrisRealmSettingsAndDefaultScopesHaveSpecificSentences() {
        assertThat(sentences(LabSamples.pristine(), LabSamples.wildcardRedirects())).containsExactly(
                "Client 'shop-web': redirect URI '*' was added",
                "Client 'shop-web': redirect URI 'https://shop.example.com/*' was added");
        assertThat(sentences(LabSamples.pristine(), LabSamples.bruteForceOn())).containsExactly(
                "Realm setting 'bruteForceProtected' changed from false to true");
        assertThat(sentences(LabSamples.pristine(), LabSamples.clientScopeMovedToOptional())).containsExactly(
                "Client scope 'roles' was removed from the default client scopes of client 'shop-web'",
                "Client scope 'roles' was added to the optional client scopes of client 'shop-web'");
        assertThat(sentences(LabSamples.pristine(), LabSamples.realmDefaultScopeRemoved())).containsExactly(
                "Client scope 'roles' was removed from the realm default client scopes");
    }

    @Test
    void aNewClientIsOneItemAndNotOneItemPerField() {
        List<ChangeItem> items = describe(LabSamples.pristine(), LabSamples.clientCreated());

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.sentence()).isEqualTo("Client 'partner-portal' was created");
            assertThat(item.after().path("clientId").asString()).isEqualTo("partner-portal");
        });
        assertThat(sentences(LabSamples.clientCreated(), LabSamples.pristine()))
                .containsExactly("Client 'partner-portal' was deleted");
    }

    @Test
    void changesInsideOneProtocolMapperBecomeOneItem() {
        assertThat(describe(LabSamples.pristine(), LabSamples.rolesMapperChanged())).singleElement().satisfies(item -> {
            assertThat(item.pointer()).isEqualTo("/clientScopes/roles/protocolMappers/realm roles");
            assertThat(item.kind()).isEqualTo(DifferenceKind.CHANGED);
            assertThat(item.differences()).hasSize(2);
            assertThat(item.sentence()).isEqualTo("Client scope 'roles': protocol mapper 'realm roles' was changed:"
                    + " 'access.token.claim' changed from 'true' to 'false'; 'claim.name' changed from"
                    + " 'realm_access.roles' to 'roles'");
        });
        assertThat(sentences(LabSamples.pristine(), LabSamples.rolesMapperDeleted()))
                .containsExactly("Client scope 'roles': protocol mapper 'realm roles' was deleted");
    }

    @Test
    void keycloakDefaultsAreNamedAsSuch() {
        assertThat(sentences(LabSamples.pristine(), LabSamples.clientMapperSavedUnchanged())).singleElement()
                .asString()
                .startsWith("Client 'account-console': protocol mapper 'audience resolve' was changed:")
                .contains("'access.token.claim' was set to 'true' (no effect: Keycloak's default)");
    }

    @Test
    void renamesReadAsOneSentence() {
        Renames renames = Renames.of(Map.of(
                List.of("clients", "shop-web"), List.of("clients", "shop-portal"),
                List.of("clientScopes", "email", "protocolMappers", "email verified"),
                List.of("clientScopes", "email", "protocolMappers", "email-verified")));
        ObjectNode after = (ObjectNode) renames.rewrite(LabSamples.pristine());
        LabSamples.object(after, "/clients/shop-portal").put("clientId", "shop-portal");
        LabSamples.object(after, "/clientScopes/email/protocolMappers/email-verified").put("name", "email-verified");

        assertThat(sentences(renames.rewrite(LabSamples.pristine()), after)).containsExactlyInAnyOrder(
                "Client 'shop-web' was renamed to 'shop-portal'",
                "Client scope 'email': protocol mapper 'email verified' was renamed to 'email-verified'");
    }

    @Test
    void aSingleComponentValueThatChangesIsOneItem() {
        ObjectNode after = LabSamples.pristine();
        ArrayNode priority = (ArrayNode) after.at("/components/org.keycloak.keys.KeyProvider/rsa-generated/config/priority");
        priority.removeAll();
        priority.add("200");

        assertThat(describe(LabSamples.pristine(), after)).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(DifferenceKind.CHANGED);
            assertThat(item.sentence()).isEqualTo("Component 'rsa-generated': setting 'config.priority' changed from '100'"
                    + " to '200'");
            assertThat(item.differences()).hasSize(2);
        });
    }

    @Test
    void manyValuesAddedToOneListBecomeOneItem() {
        ObjectNode after = LabSamples.pristine();
        ArrayNode types = (ArrayNode) after.at("/realm/enabledEventTypes");
        for (String type : List.of("LOGIN", "LOGIN_ERROR", "LOGOUT", "REGISTER", "CODE_TO_TOKEN", "CLIENT_LOGIN")) {
            types.add(type);
        }

        assertThat(describe(LabSamples.pristine(), after)).singleElement().satisfies(item -> {
            assertThat(item.differences()).hasSize(6);
            assertThat(item.elements()).hasSize(6);
            assertThat(item.sentence()).isEqualTo("Realm setting 'enabledEventTypes': 6 values were added ('CLIENT_LOGIN',"
                    + " 'CODE_TO_TOKEN', 'LOGIN' and 3 more)");
        });
    }

    @Test
    void aLostPermissionIsDescribedAsAReaderChange() {
        assertThat(describe(LabSamples.pristine(), LabSamples.identityProvidersHidden())).singleElement()
                .satisfies(item -> {
                    assertThat(item.category()).isEqualTo(DifferenceCategory.PERMISSION);
                    assertThat(item.sentence()).startsWith("Canarealm can no longer read the identity providers")
                            .contains("view-identity-providers")
                            .endsWith("This is not a change of the realm itself");
                });
        assertThat(sentences(LabSamples.identityProvidersHidden(), LabSamples.pristine())).singleElement().asString()
                .startsWith("Canarealm can read the identity providers of this realm again");
    }

    @Test
    void aFormatChangeSaysItIsANewBaseline() {
        ObjectNode upgraded = LabSamples.pristine();
        upgraded.put("format", 2);

        assertThat(sentences(LabSamples.pristine(), upgraded)).singleElement().asString()
                .contains("format changed from 1 to 2").contains("new baseline");
    }

    @Test
    void anythingWithoutASpecificDescriberGetsAGenericSentence() {
        ObjectNode after = LabSamples.pristine();
        ((ObjectNode) after.at("/clients/shop-web/attributes")).put("canarealm.test", "on");
        ((ObjectNode) after.at("/realm")).put("displayName", "Shop");
        ((ObjectNode) after.at("/requiredActions/CONFIGURE_TOTP")).put("priority", 999);

        assertThat(sentences(LabSamples.pristine(), after)).contains(
                "Client 'shop-web': setting 'attributes.canarealm.test' was set to 'on'",
                "Required action 'CONFIGURE_TOTP': setting 'priority' changed from "
                        + LabSamples.pristine().at("/requiredActions/CONFIGURE_TOTP/priority").asInt() + " to 999");
        assertThat(sentences(LabSamples.pristine(), after)).anyMatch(sentence -> sentence.startsWith("Realm setting 'displayName'"));
    }

    @Test
    void hardCodedClaimValuesAndSecretsAreNotRepeated() {
        String mapper = """
                {'name': 'tenant', 'protocol': 'openid-connect', 'protocolMapper': 'oidc-hardcoded-claim-mapper',
                 'consentRequired': false, 'config': {'claim.name': 'tenant', 'claim.value': 'VALUE'}}""";
        ObjectNode before = LabSamples.pristine();
        ((ObjectNode) before.at("/clients/shop-web/protocolMappers"))
                .set("tenant", CanonicalJson.parse(mapper.replace('\'', '"').replace("VALUE", "acme-old")));
        ObjectNode after = before.deepCopy();
        ((ObjectNode) after.at("/clients/shop-web/protocolMappers/tenant/config")).put("claim.value", "acme-new");
        ((ObjectNode) after.at("/clients/shop-web/attributes")).put("claim.value", "plain-new");

        assertThat(sentences(before, after)).containsExactly(
                "Client 'shop-web': setting 'attributes.claim.value' was added",
                "Client 'shop-web': protocol mapper 'tenant' was changed: 'claim.value' changed")
                .noneMatch(sentence -> sentence.contains("acme") || sentence.contains("plain-new"));
    }

    @Test
    void longNamesAreShortened() {
        String longRole = "R".repeat(300);
        ObjectNode after = LabSamples.pristine();
        ((ArrayNode) after.at("/clientScopes/roles/scopeMappings/realm")).add(longRole);

        assertThat(sentences(LabSamples.pristine(), after)).singleElement().asString()
                .hasSizeLessThan(200).contains("...");
    }
}
