// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.rules;

import static com.canarealm.core.rules.RuleTesting.findings;
import static com.canarealm.core.rules.RuleTesting.resolved;
import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.CanonicalJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class ProtocolMapperRuleTest {

    private final ProtocolMapperRule rule = new ProtocolMapperRule();

    private static ObjectNode withoutClientMapper() {
        ObjectNode document = LabSamples.pristine();
        LabSamples.object(document, "/clients/account-console/protocolMappers").remove("audience resolve");
        return document;
    }

    private static ObjectNode emailMapperChanged() {
        ObjectNode document = LabSamples.pristine();
        LabSamples.object(document, "/clientScopes/email/protocolMappers/email/config").put("claim.name", "mail");
        return document;
    }

    @Test
    void aDeletedClientMapperIsADangerUntilAMapperOfTheSameTypeExistsAgain() {
        assertThat(findings(rule, LabSamples.pristine(), withoutClientMapper())).singleElement().satisfies(finding -> {
            assertThat(finding.ruleId()).isEqualTo("protocol-mapper");
            assertThat(finding.severity()).isEqualTo(Severity.DANGER);
            assertThat(finding.subjectKey()).isEqualTo("client:account-console|mapper:audience resolve");
            assertThat(finding.title()).isEqualTo("Protocol mapper 'audience resolve' was deleted from client 'account-console'");
            assertThat(finding.explanation()).startsWith("Tokens of client 'account-console' no longer contain");
            assertThat(finding.suggestedFix()).contains("of type oidc-audience-resolve-mapper");
            assertThat(resolved(rule, finding, withoutClientMapper())).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
            assertThat(resolved(rule, finding, LabSamples.clientMapperSavedUnchanged())).isTrue();
            ObjectNode clientDeleted = withoutClientMapper();
            LabSamples.object(clientDeleted, "/clients").remove("account-console");
            assertThat(resolved(rule, finding, clientDeleted)).isTrue();
        });
    }

    @Test
    void aChangedClientScopeMapperIsAWarningUntilItHasItsOldSettings() {
        assertThat(findings(rule, LabSamples.pristine(), emailMapperChanged())).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
            assertThat(finding.subjectKey()).isEqualTo("clientScope:email|mapper:email");
            assertThat(finding.title()).isEqualTo("Protocol mapper 'email' of client scope 'email' was changed");
            assertThat(finding.explanation()).contains("'claim.name' changed from 'email' to 'mail'")
                    .contains("every client that uses client scope 'email'");
            assertThat(finding.suggestedFix()).contains("'claim.name' = 'email'");
            assertThat(resolved(rule, finding, emailMapperChanged())).isFalse();
            assertThat(resolved(rule, finding, LabSamples.pristine())).isTrue();
            ObjectNode mapperDeleted = LabSamples.pristine();
            LabSamples.object(mapperDeleted, "/clientScopes/email/protocolMappers").remove("email");
            assertThat(resolved(rule, finding, mapperDeleted)).isTrue();
        });
    }

    @Test
    void aMapperReCreatedWithOtherSettingsFixesTheDeletionButWarnsAboutTheDifference() {
        Finding deleted = findings(rule, LabSamples.pristine(), withoutClientMapper()).getFirst();
        ObjectNode recreated = LabSamples.pristine();
        LabSamples.object(recreated, "/clients/account-console/protocolMappers/audience resolve/config")
                .put("access.token.claim", "false");

        Resolution resolution = RuleTesting.resolution(rule, deleted, withoutClientMapper(), recreated);

        assertThat(resolution.outcome()).isEqualTo(Resolution.Outcome.FIXED);
        assertThat(resolution.reason()).contains("exists again").contains("other settings");
        assertThat(resolution.followUps()).singleElement().satisfies(followUp -> {
            assertThat(followUp.severity()).isEqualTo(Severity.WARNING);
            assertThat(followUp.subjectKey()).isEqualTo(deleted.subjectKey());
            assertThat(RuleTesting.resolved(rule, followUp, recreated)).isFalse();
            assertThat(RuleTesting.resolved(rule, followUp, LabSamples.pristine())).isTrue();
        });
    }

    @Test
    void aDeletedMapperOfADeletedClientIsGoneNotFixed() {
        Finding deleted = findings(rule, LabSamples.pristine(), withoutClientMapper()).getFirst();
        ObjectNode clientDeleted = withoutClientMapper();
        LabSamples.object(clientDeleted, "/clients").remove("account-console");

        Resolution resolution = RuleTesting.resolution(rule, deleted, withoutClientMapper(), clientDeleted);

        assertThat(resolution.outcome()).isEqualTo(Resolution.Outcome.GONE);
        assertThat(resolution.reason()).isEqualTo("client 'account-console' was deleted");
    }

    @Test
    void aRenamedMapperIsNoFinding() {
        ObjectNode before = LabSamples.pristine();
        ObjectNode after = LabSamples.pristine();
        ObjectNode mappers = LabSamples.object(after, "/clientScopes/email/protocolMappers");
        ObjectNode mapper = (ObjectNode) mappers.remove("email");
        mappers.set("email", mapper);
        mapper.put("name", "email");
        LabSamples.object(before, "/clientScopes/email/protocolMappers/email").put("name", "mail-address");

        assertThat(findings(rule, before, after)).isEmpty();
    }

    @Test
    void savingAMapperUnchangedIsNoFinding() {
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.clientMapperSavedUnchanged())).isEmpty();
        assertThat(findings(rule, LabSamples.clientMapperSavedUnchanged(), LabSamples.pristine())).isEmpty();
    }

    @Test
    void addedMappersAndTheRolesScopeAreNotThisRulesBusiness() {
        assertThat(findings(rule, withoutClientMapper(), LabSamples.pristine())).isEmpty();
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.rolesMapperDeleted())).isEmpty();
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.rolesMapperChanged())).isEmpty();
        assertThat(findings(rule, LabSamples.pristine(), LabSamples.incident())).isEmpty();
    }

    @Test
    void hardCodedClaimValuesAreNotRepeatedInTheFinding() {
        String mapper = """
                {"name": "tenant", "protocol": "openid-connect", "protocolMapper": "oidc-hardcoded-claim-mapper",
                 "consentRequired": false, "config": {"claim.name": "tenant", "claim.value": "acme-old"}}""";
        ObjectNode before = LabSamples.pristine();
        LabSamples.object(before, "/clients/shop-web/protocolMappers").set("tenant", CanonicalJson.parse(mapper));
        ObjectNode after = before.deepCopy();
        LabSamples.object(after, "/clients/shop-web/protocolMappers/tenant/config").put("claim.value", "acme-new");

        assertThat(findings(rule, before, after)).singleElement().satisfies(finding -> {
            assertThat(finding.explanation() + finding.suggestedFix() + finding.title()).doesNotContain("acme");
            assertThat(finding.explanation()).contains("'claim.value' changed");
        });
        ObjectNode deleted = before.deepCopy();
        LabSamples.object(deleted, "/clients/shop-web/protocolMappers").remove("tenant");
        assertThat(findings(rule, before, deleted)).singleElement()
                .satisfies(finding -> assertThat(finding.suggestedFix()).contains("'claim.value' = (hidden)")
                        .doesNotContain("acme"));
    }
}
