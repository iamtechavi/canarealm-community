// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.rules.RuleTesting.findings;
import static com.canarealm.core.rules.RuleTesting.resolved;
import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.lab.LabSamples;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class DefaultScopeRemovedRuleTest {

    private final DefaultScopeRemovedRule rule = new DefaultScopeRemovedRule();

    @Test
    void aScopeRemovedFromTheDefaultsOfAClientIsADanger() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.clientDefaultScopeRemoved())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.ruleId()).isEqualTo("default-scope-removed");
                    assertThat(finding.severity()).isEqualTo(Severity.DANGER);
                    assertThat(finding.subjectKey()).isEqualTo("client:shop-web|defaultScope:roles");
                    assertThat(finding.title()).isEqualTo(
                            "Client scope 'roles' was removed from the default client scopes of client 'shop-web'");
                    assertThat(finding.explanation()).contains("realm_access.roles").contains("silently lack");
                    assertThat(resolved(rule, finding, LabSamples.clientDefaultScopeRemoved())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                    ObjectNode clientDeleted = LabSamples.clientDefaultScopeRemoved();
                    LabSamples.object(clientDeleted, "/clients").remove("shop-web");
                    assertThat(resolved(rule, finding, clientDeleted)).isTrue();
                });
    }

    @Test
    void movingAScopeFromDefaultToOptionalAlsoFires() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.clientScopeMovedToOptional())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.subjectKey()).isEqualTo("client:shop-web|defaultScope:roles");
                    assertThat(finding.title()).contains("was moved from the default client scopes of client 'shop-web'");
                    assertThat(finding.causes()).hasSize(2);
                    assertThat(resolved(rule, finding, LabSamples.clientScopeMovedToOptional())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                });
    }

    @Test
    void aScopeRemovedFromTheRealmDefaultsIsADanger() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.realmDefaultScopeRemoved())).singleElement()
                .satisfies(finding -> {
                    assertThat(finding.subjectKey()).isEqualTo("realmDefault:roles");
                    assertThat(finding.title()).isEqualTo("Client scope 'roles' was removed from the realm default client scopes");
                    assertThat(finding.explanation()).contains("Clients created from now on");
                    assertThat(resolved(rule, finding, LabSamples.realmDefaultScopeRemoved())).isFalse();
                    assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
                });
    }

    @Test
    void optionalScopesAndAddedScopesAreNoFinding() {
        ObjectNode optionalRemoved = LabSamples.pristine();
        LabSamples.removeElement(optionalRemoved, "/clients/shop-web/optionalClientScopes", "address");

        assertThat(findings(rule, LabSamples.pristine(), optionalRemoved)).isEmpty();
        assertThat(findings(rule, LabSamples.clientDefaultScopeRemoved(), LabSamples.pristine())).isEmpty();
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.pristine())).isEmpty();
    }

    @Test
    void aDeletedDefaultScopeIsOneFindingAndNotOnePerClient() {
        ObjectNode deleted = LabSamples.pristine();
        LabSamples.object(deleted, "/clientScopes").remove("email");
        LabSamples.removeElement(deleted, "/realmDefaultClientScopes/default", "email");
        int clients = 0;
        for (Map.Entry<String, JsonNode> client : deleted.path("clients").properties()) {
            if (RealmFacts.contains(client.getValue().path("defaultClientScopes"), "email")) {
                LabSamples.removeElement(deleted, "/clients/" + client.getKey() + "/defaultClientScopes", "email");
                clients++;
            }
        }

        assertThat(clients).isGreaterThan(1);
        assertThat(findings(rule, LabSamples.pristine(), deleted)).singleElement().satisfies(finding -> {
            assertThat(finding.subjectKey()).isEqualTo("clientScope:email|deleted");
            assertThat(finding.causes()).hasSizeGreaterThan(2);
            assertThat(finding.causes().getFirst().pointer()).isEqualTo("/clientScopes/email");
            assertThat(resolved(rule, finding, deleted)).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
            ObjectNode recreatedOnly = deleted.deepCopy();
            LabSamples.object(recreatedOnly, "/clientScopes").set("email", LabSamples.pristine().at("/clientScopes/email"));
            assertThat(resolved(rule, finding, recreatedOnly)).isFalse();
        });
    }

    @Test
    void oneScopeRemovedFromManyClientsIsOneFinding() {
        ObjectNode removed = LabSamples.pristine();
        for (String client : List.of("shop-web", "shop-api", "account")) {
            LabSamples.removeElement(removed, "/clients/" + client + "/defaultClientScopes", "basic");
        }

        assertThat(findings(rule, LabSamples.pristine(), removed)).singleElement().satisfies(finding -> {
            assertThat(finding.subjectKey()).isEqualTo("clients:account,shop-api,shop-web|defaultScope:basic");
            assertThat(finding.title()).isEqualTo("Client scope 'basic' was removed from the default client scopes of 3"
                    + " clients ('shop-api', 'shop-web' and 'account')");
            assertThat(finding.explanation()).contains("sub").contains("Without 'sub'");
            assertThat(finding.causes()).hasSize(3);
            ObjectNode partlyFixed = removed.deepCopy();
            LabSamples.addElementSorted(partlyFixed, "/clients/shop-web/defaultClientScopes", "basic");
            assertThat(resolved(rule, finding, partlyFixed)).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
        });
    }

    @Test
    void aClientProblemStaysOpenWhenTheScopeIsDeleted() {
        Finding finding = findings(rule, LabSamples.pristine(), LabSamples.clientDefaultScopeRemoved()).getFirst();
        ObjectNode scopeDeleted = LabSamples.clientDefaultScopeRemoved();
        LabSamples.object(scopeDeleted, "/clientScopes").remove("roles");

        assertThat(resolved(rule, finding, scopeDeleted)).isFalse();
    }

    @Test
    void bearerOnlyClientsAreAWarning() {
        ObjectNode removed = LabSamples.pristine();
        LabSamples.removeElement(removed, "/clients/broker/defaultClientScopes", "web-origins");

        assertThat(findings(rule, LabSamples.pristine(), removed)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.explanation()).contains("bearer-only").contains("CORS");
        });
    }

    @Test
    void aDeletedOptionalScopeInUseIsAWarning() {
        ObjectNode deleted = LabSamples.pristine();
        LabSamples.object(deleted, "/clientScopes").remove("phone");
        LabSamples.removeElement(deleted, "/realmDefaultClientScopes/optional", "phone");
        for (Map.Entry<String, JsonNode> client : LabSamples.pristine().path("clients").properties()) {
            if (RealmFacts.contains(client.getValue().path("optionalClientScopes"), "phone")) {
                LabSamples.removeElement(deleted, "/clients/" + client.getKey() + "/optionalClientScopes", "phone");
            }
        }

        assertThat(findings(rule, LabSamples.pristine(), deleted)).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.subjectKey()).isEqualTo("clientScope:phone|deleted");
            assertThat(finding.title()).endsWith("it was an optional client scope");
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
        });
    }

    @Test
    void aScopeMovedToOptionalIsFixedByChangingItsTypeBack() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.clientScopeMovedToOptional())).singleElement()
                .satisfies(finding -> assertThat(finding.suggestedFix()).startsWith("Change the assigned type of 'roles'"
                        + " from Optional back to Default"));
    }

    @Test
    void theRolesScopeDeletionIsLeftToTheScopeMappingRule() {
        ObjectNode deleted = LabSamples.pristine();
        LabSamples.object(deleted, "/clientScopes").remove("roles");
        LabSamples.removeElement(deleted, "/realmDefaultClientScopes/default", "roles");
        LabSamples.removeElement(deleted, "/clients/shop-web/defaultClientScopes", "roles");

        assertThat(findings(rule, LabSamples.pristine(), deleted)).isEmpty();
    }
}
