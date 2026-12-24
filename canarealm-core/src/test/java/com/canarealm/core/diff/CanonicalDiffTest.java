// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.CanonicalJson;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class CanonicalDiffTest {

    private static Diff diff(JsonNode previous, JsonNode current) {
        return CanonicalDiff.compare(LabSamples.reparse(previous), LabSamples.reparse(current));
    }

    private static JsonNode json(String text) {
        return CanonicalJson.parse(text.replace('\'', '"'));
    }

    @Test
    void theIncidentIsExactlyARoleAddedToTheScopeMappingAndANewRole() {
        Diff diff = diff(LabSamples.pristine(), LabSamples.incident());

        assertThat(diff.formatChanged()).isFalse();
        assertThat(diff.differences()).hasSize(2);
        Difference mapping = diff.differences().get(0);
        assertThat(mapping.pointer()).isEqualTo("/clientScopes/roles/scopeMappings/realm");
        assertThat(mapping.kind()).isEqualTo(DifferenceKind.ADDED);
        assertThat(mapping.category()).isEqualTo(DifferenceCategory.REALM);
        assertThat(mapping.element()).isTrue();
        assertThat(mapping.elementText()).isEqualTo("SALES_MANAGER");
        Difference role = diff.differences().get(1);
        assertThat(role.pointer()).isEqualTo("/roles/SALES_MANAGER");
        assertThat(role.kind()).isEqualTo(DifferenceKind.ADDED);
        assertThat(role.element()).isFalse();
        assertThat(role.after().path("description").asString()).isEqualTo(LabSamples.INCIDENT_ROLE_DESCRIPTION);
    }

    @Test
    void theFixReversesTheIncident() {
        Diff diff = diff(LabSamples.incident(), LabSamples.pristine());

        assertThat(diff.differences()).extracting(Difference::pointer, Difference::kind).containsExactly(
                tuple("/clientScopes/roles/scopeMappings/realm", DifferenceKind.REMOVED),
                tuple("/roles/SALES_MANAGER", DifferenceKind.REMOVED));
        assertThat(diff.differences().getFirst().before().asString()).isEqualTo("SALES_MANAGER");
    }

    @Test
    void theSameDocumentHasNoDifferences() {
        assertThat(diff(LabSamples.pristine(), LabSamples.pristine()).isEmpty()).isTrue();
    }

    @Test
    void aNewFormatIsReportedAloneAsAFormatChange() {
        ObjectNode upgraded = LabSamples.incident();
        upgraded.put("format", 2);

        Diff diff = diff(LabSamples.pristine(), upgraded);

        assertThat(diff.formatChanged()).isTrue();
        assertThat(diff.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.category()).isEqualTo(DifferenceCategory.FORMAT);
            assertThat(difference.before().asInt()).isEqualTo(1);
            assertThat(difference.after().asInt()).isEqualTo(2);
        });
        assertThat(diff.realmDifferences()).isEmpty();
    }

    @Test
    void aSectionThatBecomesInvisibleIsOnePermissionChangeAndNotADeletion() {
        Diff hidden = diff(LabSamples.pristine(), LabSamples.identityProvidersHidden());

        assertThat(hidden.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.category()).isEqualTo(DifferenceCategory.PERMISSION);
            assertThat(difference.kind()).isEqualTo(DifferenceKind.ADDED);
            assertThat(difference.after().asString()).isEqualTo("identityProviders");
        });
        assertThat(hidden.realmDifferences()).isEmpty();

        Diff visibleAgain = diff(LabSamples.identityProvidersHidden(), LabSamples.pristine());
        assertThat(visibleAgain.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.category()).isEqualTo(DifferenceCategory.PERMISSION);
            assertThat(difference.kind()).isEqualTo(DifferenceKind.REMOVED);
        });
    }

    @Test
    void hiddenGroupsAlsoHideTheDefaultGroups() {
        JsonNode before = json("{'format': 1, 'groups': {'/a': {}}, 'defaultGroups': ['/a'], 'notVisible': []}");
        JsonNode after = json("{'format': 1, 'notVisible': ['groups']}");

        assertThat(CanonicalDiff.compare(before, after).differences()).singleElement()
                .extracting(Difference::category).isEqualTo(DifferenceCategory.PERMISSION);
    }

    @Test
    void aNewClientIsOneDifferenceForTheWholeObject() {
        Diff created = diff(LabSamples.pristine(), LabSamples.clientCreated());

        assertThat(created.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.pointer()).isEqualTo("/clients/partner-portal");
            assertThat(difference.kind()).isEqualTo(DifferenceKind.ADDED);
            assertThat(difference.after().size()).isGreaterThan(20);
        });
        assertThat(diff(LabSamples.clientCreated(), LabSamples.pristine()).differences()).singleElement()
                .extracting(Difference::kind).isEqualTo(DifferenceKind.REMOVED);
    }

    @Test
    void aMissingClientMappingKeyCountsAsAnEmptySet() {
        Diff added = diff(LabSamples.pristine(), LabSamples.clientRoleMapped());

        assertThat(added.differences()).singleElement().satisfies(difference -> {
            assertThat(difference.pointer()).isEqualTo("/clientScopes/roles/scopeMappings/client/shop-api");
            assertThat(difference.element()).isTrue();
            assertThat(difference.kind()).isEqualTo(DifferenceKind.ADDED);
            assertThat(difference.elementText()).isEqualTo("orders:read");
        });
        assertThat(diff(LabSamples.clientRoleMapped(), LabSamples.pristine()).differences()).singleElement()
                .satisfies(difference -> {
                    assertThat(difference.kind()).isEqualTo(DifferenceKind.REMOVED);
                    assertThat(difference.elementText()).isEqualTo("orders:read");
                });
    }

    @Test
    void setLikeArraysAreComparedAsSets() {
        Diff moved = diff(LabSamples.pristine(), LabSamples.clientScopeMovedToOptional());

        assertThat(moved.differences()).extracting(Difference::pointer, Difference::kind, Difference::elementText)
                .containsExactly(
                        tuple("/clients/shop-web/defaultClientScopes", DifferenceKind.REMOVED, "roles"),
                        tuple("/clients/shop-web/optionalClientScopes", DifferenceKind.ADDED, "roles"));

        JsonNode before = json("{'format': 1, 'realm': {'supportedLocales': ['de', 'en']}, 'notVisible': []}");
        JsonNode after = json("{'format': 1, 'realm': {'supportedLocales': ['en', 'de']}, 'notVisible': []}");
        assertThat(CanonicalDiff.compare(before, after).isEmpty()).isTrue();
    }

    @Test
    void orderSensitiveArraysAreComparedByPosition() {
        JsonNode before = json("{'format': 1, 'realm': {'otpSupportedApplications': ['a', 'b']}, 'notVisible': []}");
        JsonNode swapped = json("{'format': 1, 'realm': {'otpSupportedApplications': ['b', 'a']}, 'notVisible': []}");
        JsonNode longer = json("{'format': 1, 'realm': {'otpSupportedApplications': ['a', 'b', 'c']}, 'notVisible': []}");

        assertThat(CanonicalDiff.compare(before, swapped).differences())
                .extracting(Difference::pointer, Difference::kind)
                .containsExactly(
                        tuple("/realm/otpSupportedApplications/0", DifferenceKind.CHANGED),
                        tuple("/realm/otpSupportedApplications/1", DifferenceKind.CHANGED));
        assertThat(CanonicalDiff.compare(before, longer).differences()).singleElement().satisfies(difference -> {
            assertThat(difference.pointer()).isEqualTo("/realm/otpSupportedApplications");
            assertThat(difference.kind()).isEqualTo(DifferenceKind.CHANGED);
        });
    }

    @Test
    void aChangedFlowStepIsReportedAtItsPosition() {
        ObjectNode changed = LabSamples.pristine();
        ObjectNode step = (ObjectNode) changed.at("/authenticationFlows/browser/executions/1");
        String requirement = step.path("requirement").asString();
        step.put("requirement", requirement.equals("DISABLED") ? "REQUIRED" : "DISABLED");

        assertThat(diff(LabSamples.pristine(), changed).differences()).singleElement()
                .extracting(Difference::pointer).isEqualTo("/authenticationFlows/browser/executions/1/requirement");
    }

    @Test
    void aScalarChangeKeepsBothValues() {
        assertThat(diff(LabSamples.pristine(), LabSamples.bruteForceOn()).differences()).singleElement()
                .satisfies(difference -> {
                    assertThat(difference.path()).isEqualTo(List.of("realm", "bruteForceProtected"));
                    assertThat(difference.kind()).isEqualTo(DifferenceKind.CHANGED);
                    assertThat(difference.before().asBoolean()).isFalse();
                    assertThat(difference.after().asBoolean()).isTrue();
                });
    }

    @Test
    void addedKeycloakDefaultsAreMarkedAsNoise() {
        JsonNode pristine = LabSamples.reparse(LabSamples.pristine());
        JsonNode saved = LabSamples.reparse(LabSamples.clientMapperSavedUnchanged());
        List<Difference> differences = diff(LabSamples.pristine(), LabSamples.clientMapperSavedUnchanged()).differences();

        assertThat(differences).hasSize(2).allMatch(difference -> KeycloakDefaults.isNoise(difference, pristine, saved));
        JsonNode changed = LabSamples.reparse(LabSamples.rolesMapperChanged());
        assertThat(diff(LabSamples.pristine(), LabSamples.rolesMapperChanged()).differences())
                .noneMatch(difference -> KeycloakDefaults.isNoise(difference, pristine, changed));
    }

    @Test
    void onlyFlagsWithTheSameEffectiveValueAreNoise() {
        ObjectNode before = LabSamples.pristine();
        ObjectNode after = LabSamples.pristine();
        ObjectNode realmRoles = LabSamples.object(after, "/clientScopes/roles/protocolMappers/realm roles/config");
        realmRoles.put("userinfo.token.claim", "true");
        realmRoles.put("lightweight.claim", "false");
        realmRoles.put("id.token.claim", "false");
        ObjectNode email = LabSamples.object(after, "/clientScopes/email/protocolMappers/email/config");
        email.remove("introspection.token.claim");
        JsonNode previous = LabSamples.reparse(before);
        JsonNode current = LabSamples.reparse(after);

        List<Difference> differences = diff(before, after).differences();

        assertThat(differences).filteredOn(difference -> KeycloakDefaults.isNoise(difference, previous, current))
                .extracting(difference -> difference.path().getLast())
                .containsExactlyInAnyOrder("lightweight.claim", "id.token.claim", "introspection.token.claim");
        assertThat(differences).filteredOn(difference -> !KeycloakDefaults.isNoise(difference, previous, current))
                .extracting(difference -> difference.path().getLast()).containsExactly("userinfo.token.claim");
    }

    @Test
    void aMissingAccessTokenFlagMeansFalseExceptForTheAudienceAndOriginMappers() {
        JsonNode generic = CanonicalJson.parse("{\"protocolMapper\": \"oidc-usermodel-attribute-mapper\", \"config\": {}}");
        JsonNode audience = CanonicalJson.parse("{\"protocolMapper\": \"oidc-audience-resolve-mapper\", \"config\": {}}");
        JsonNode withId = CanonicalJson.parse("{\"protocolMapper\": \"oidc-usermodel-attribute-mapper\","
                + " \"config\": {\"id.token.claim\": \"true\", \"access.token.claim\": \"true\"}}");

        assertThat(KeycloakDefaults.effectiveFlag("access.token.claim", generic)).isFalse();
        assertThat(KeycloakDefaults.effectiveFlag("introspection.token.claim", generic)).isFalse();
        assertThat(KeycloakDefaults.effectiveFlag("access.token.claim", audience)).isTrue();
        assertThat(KeycloakDefaults.effectiveFlag("introspection.token.claim", audience)).isTrue();
        assertThat(KeycloakDefaults.effectiveFlag("userinfo.token.claim", withId)).isTrue();
        assertThat(KeycloakDefaults.effectiveFlag("introspection.token.claim", withId)).isTrue();
        assertThat(KeycloakDefaults.effectiveFlag("lightweight.claim", withId)).isFalse();
    }
}
