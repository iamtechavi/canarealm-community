// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.rules.RuleTesting.findings;
import static com.canarealm.core.rules.RuleTesting.resolved;
import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.diff.Renames;
import com.canarealm.core.lab.LabSamples;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ScopeMappingRuleTest {

    private final ScopeMappingRule rule = new ScopeMappingRule();

    @Test
    void theIncidentIsADangerWithAStableSubject() {
        List<Finding> findings = findings(rule, LabSamples.pristine(), LabSamples.incident());

        assertThat(findings).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("scope-mapping");
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|realmRole:SALES_MANAGER");
            assertThat(finding.title()).isEqualTo("Role SALES_MANAGER was added to client scope 'roles'");
            assertThat(finding.explanation()).contains("had no role scope mappings").contains("realm_access")
                    .contains("resource_access").contains("realm default client scope");
            assertThat(finding.explanation()).contains("Full scope allowed turned off: for 3 clients ('canarealm-reader',"
                    + " 'account' and 'account-console')").doesNotContain("they do not add roles to tokens");
            assertThat(finding.suggestedFix()).contains("Remove role SALES_MANAGER from the scope mapping of client"
                    + " scope 'roles'").contains("lets the mapped role into their tokens")
                    .doesNotContain("does not put the role into tokens");
            assertThat(finding.causes()).singleElement().satisfies(cause -> {
                assertThat(cause.pointer()).isEqualTo("/clientScopes/roles/scopeMappings/realm");
                assertThat(cause.elementText()).isEqualTo("SALES_MANAGER");
            });
        });
    }

    @Test
    void theIncidentIsResolvedWhenTheRoleIsNoLongerMappedWhicheverWayItWasRemoved() {
        Finding finding = findings(rule, LabSamples.pristine(), LabSamples.incident()).getFirst();

        assertThat(resolved(rule, finding, LabSamples.incident())).isFalse();
        assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
        ObjectNode roleStillThere = LabSamples.incident();
        LabSamples.removeElement(roleStillThere, "/clientScopes/roles/scopeMappings/realm", "SALES_MANAGER");
        assertThat(resolved(rule, finding, roleStillThere)).isTrue();
        ObjectNode scopeDeleted = LabSamples.incident();
        LabSamples.object(scopeDeleted, "/clientScopes").remove("roles");
        assertThat(resolved(rule, finding, scopeDeleted)).isTrue();
    }

    @Test
    void theBaselineAndTheFixAreNoFinding() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.pristine())).isEmpty();
        assertThat(findings(rule, LabSamples.incident(), LabSamples.pristine())).isEmpty();
        assertThat(LabSamples.pristine().at("/clientScopes/offline_access/scopeMappings/realm").get(0).asString())
                .isEqualTo("offline_access");
    }

    @Test
    void aClientRoleInTheScopeMappingIsADangerToo() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.clientRoleMapped())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.severity()).isEqualTo(Severity.DANGER);
                    assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|clientRole:shop-api/orders:read");
                    assertThat(finding.title()).isEqualTo(
                            "Client role orders:read of client 'shop-api' was added to client scope 'roles'");
                    assertThat(resolved(rule, finding, LabSamples.clientRoleMapped())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                });
    }

    @Test
    void anotherRoleOnAnAlreadyRestrictedDefaultScopeIsStillADanger() {
        ObjectNode twoRoles = LabSamples.incident();
        LabSamples.addElementSorted(twoRoles, "/clientScopes/roles/scopeMappings/realm", "customer");

        assertThat(findings(rule, LabSamples.incident(), twoRoles)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|realmRole:customer");
            assertThat(finding.explanation()).contains("already had role scope mappings before this change ('SALES_MANAGER')")
                    .contains("only to holders of one of 'SALES_MANAGER' and 'customer'");
        });
    }

    @Test
    void aRoleThatReplacesAnotherOneIsADangerThatDescribesTheNewState() {
        ObjectNode replaced = LabSamples.incident();
        LabSamples.removeElement(replaced, "/clientScopes/roles/scopeMappings/realm", "SALES_MANAGER");
        LabSamples.addElementSorted(replaced, "/clientScopes/roles/scopeMappings/realm", "customer");

        assertThat(findings(rule, LabSamples.incident(), replaced)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(finding.explanation()).contains("only to holders of one of 'customer'")
                    .doesNotContain("as well");
        });
    }

    @Test
    void theFixOfOneRoleSaysWhenTheScopeIsStillRestricted() {
        Finding first = findings(rule, LabSamples.pristine(), LabSamples.incident()).getFirst();
        ObjectNode other = LabSamples.pristine();
        LabSamples.addElementSorted(other, "/clientScopes/roles/scopeMappings/realm", "customer");

        Resolution resolution = RuleTesting.resolution(rule, first, other, other);

        assertThat(resolution.outcome()).isEqualTo(Resolution.Outcome.FIXED);
        assertThat(resolution.reason()).contains("the scope still has role scope mappings ('customer')");
    }

    @Test
    void optionalScopesInUseAreAWarningAndUnusedScopesAndTheBuiltInMappingAreIgnored() {
        ObjectNode optional = LabSamples.pristine();
        ((ArrayNode) optional.at("/clientScopes/address/scopeMappings/realm")).add("customer");
        ObjectNode unusedBefore = LabSamples.pristine();
        LabSamples.object(unusedBefore, "/clientScopes").set("unused", unusedBefore.at("/clientScopes/address").deepCopy());
        ObjectNode unusedAfter = unusedBefore.deepCopy();
        ((ArrayNode) unusedAfter.at("/clientScopes/unused/scopeMappings/realm")).add("customer");

        assertThat(findings(rule, LabSamples.pristine(), optional)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.explanation()).contains("optional client scope of");
        });
        assertThat(findings(rule, unusedBefore, unusedAfter)).isEmpty();
        ObjectNode noOffline = LabSamples.pristine();
        LabSamples.removeElement(noOffline, "/clientScopes/offline_access/scopeMappings/realm", "offline_access");
        assertThat(findings(rule, noOffline, LabSamples.pristine())).isEmpty();
    }

    @Test
    void aRenamedRoleMovesTheProblem() {
        Finding finding = findings(rule, LabSamples.pristine(), LabSamples.incident()).getFirst();
        Renames renames = Renames.of(Map.of(List.of("roles", "SALES_MANAGER"), List.of("roles", "SALES_LEAD")));

        assertThat(rule.moved(finding.subjectKey(), finding.resolveData(), renames)).hasValueSatisfying(moved -> {
            assertThat(moved.subjectKey()).isEqualTo("clientScope:roles|realmRole:SALES_LEAD");
            assertThat(moved.resolveData().path("role").asString()).isEqualTo("SALES_LEAD");
        });
        assertThat(rule.moved(finding.subjectKey(), finding.resolveData(), Renames.none())).isEmpty();
    }

    @Test
    void theAdminApiScopeWarnsAboutLockingOutTheReader() {
        ObjectNode locked = LabSamples.pristine();
        ((ArrayNode) locked.at("/clientScopes/kc-admin-api/scopeMappings/realm")).add("customer");

        assertThat(findings(rule, LabSamples.pristine(), locked)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(finding.explanation()).contains("HTTP 401").contains("default client scope of");
        });
    }

    @Test
    void aDeletedMapperOfTheRolesScopeIsADangerUntilItExistsAgain() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.rolesMapperDeleted())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.severity()).isEqualTo(Severity.DANGER);
                    assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|mapper:realm roles");
                    assertThat(finding.title()).isEqualTo("Protocol mapper 'realm roles' was deleted from client scope 'roles'");
                    assertThat(finding.explanation()).contains("realm_access.roles");
                    assertThat(finding.suggestedFix()).contains("'claim.name' = 'realm_access.roles'");
                    assertThat(resolved(rule, finding, LabSamples.rolesMapperDeleted())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                    Resolution different = RuleTesting.resolution(rule, finding, LabSamples.rolesMapperDeleted(),
                            LabSamples.rolesMapperChanged());
                    assertThat(different.outcome()).isEqualTo(Resolution.Outcome.FIXED);
                    assertThat(different.followUps()).singleElement().satisfies(followUp -> {
                        assertThat(followUp.severity()).isEqualTo(Severity.DANGER);
                        assertThat(followUp.subjectKey()).isEqualTo("clientScope:roles|mapper:realm roles");
                        assertThat(followUp.title()).contains("re-created with other settings");
                        assertThat(followUp.causes()).isNotEmpty();
                    });
                });
    }

    @Test
    void aChangedMapperOfTheRolesScopeIsResolvedByTheOldSettings() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.rolesMapperChanged())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|mapper:realm roles");
                    assertThat(finding.title()).isEqualTo("Protocol mapper 'realm roles' of client scope 'roles' was changed");
                    assertThat(finding.explanation()).contains("'claim.name' changed from 'realm_access.roles' to 'roles'");
                    assertThat(finding.causes()).hasSize(2);
                    assertThat(resolved(rule, finding, LabSamples.rolesMapperChanged())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                    ObjectNode withDefault = LabSamples.pristine();
                    LabSamples.object(withDefault, "/clientScopes/roles/protocolMappers/realm roles/config")
                            .put("lightweight.claim", "false");
                    assertThat(resolved(rule, finding, withDefault)).isTrue();
                });
    }

    @Test
    void keycloakDefaultsAndCosmeticChangesOfTheRolesScopeAreIgnored() {
        ObjectNode after = LabSamples.pristine();
        LabSamples.object(after, "/clientScopes/roles/protocolMappers/realm roles/config").put("id.token.claim", "false");
        LabSamples.object(after, "/clientScopes/roles/protocolMappers/audience resolve/config")
                .put("access.token.claim", "true");
        LabSamples.object(after, "/clientScopes/roles").put("description", "changed text");
        LabSamples.object(after, "/clientScopes/roles/attributes").put("consent.screen.text", "Roles!");

        assertThat(findings(rule, LabSamples.pristine(), after)).isEmpty();
    }

    @Test
    void aUserinfoFlagWithoutTheIdTokenFlagIsARealChange() {
        ObjectNode after = LabSamples.pristine();
        LabSamples.object(after, "/clientScopes/roles/protocolMappers/realm roles/config").put("userinfo.token.claim", "true");

        assertThat(findings(rule, LabSamples.pristine(), after)).singleElement()
                .satisfies(finding -> assertThat(finding.explanation()).contains("'userinfo.token.claim' was set to 'true'"));
    }

    @Test
    void otherSettingsOfTheRolesScopeAreADanger() {
        ObjectNode after = LabSamples.pristine();
        LabSamples.object(after, "/clientScopes/roles/attributes").put("include.in.token.scope", "true");

        assertThat(findings(rule, LabSamples.pristine(), after)).singleElement().satisfies(finding -> {
            assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|setting:attributes.include.in.token.scope");
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(resolved(rule, finding, after)).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
        });
    }

    @Test
    void deletingTheRolesScopeIsADanger() {
        ObjectNode after = LabSamples.pristine();
        LabSamples.object(after, "/clientScopes").remove("roles");

        assertThat(findings(rule, LabSamples.pristine(), after)).singleElement().satisfies(finding -> {
            assertThat(finding.subjectKey()).isEqualTo("clientScope:roles|deleted");
            assertThat(finding.title()).isEqualTo("Client scope 'roles' was deleted");
            assertThat(resolved(rule, finding, after)).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
        });
    }
}
