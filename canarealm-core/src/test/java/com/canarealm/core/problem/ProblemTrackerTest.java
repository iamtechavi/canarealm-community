// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.problem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.diff.Difference;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.rules.Finding;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Resolution;
import com.canarealm.core.rules.Rule;
import com.canarealm.core.rules.RuleInput;
import com.canarealm.core.rules.ScopeMappingRule;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalPath;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class ProblemTrackerTest {

    private static final Instant T0 = Instant.parse("2026-12-21T10:00:00Z");

    private final ProblemTracker tracker = new ProblemTracker(FreeRules.all());
    private long nextId = 1;

    private static RuleInput input(JsonNode before, JsonNode after) {
        return input(before, after, Renames.none());
    }

    private static RuleInput input(JsonNode before, JsonNode after, Renames renames) {
        JsonNode previous = renames.rewrite(LabSamples.reparse(before));
        JsonNode current = LabSamples.reparse(after);
        return new RuleInput(previous, current, CanonicalDiff.compare(previous, current), renames);
    }

    private static List<Finding> findings(RuleInput input) {
        List<Finding> findings = new ArrayList<>();
        FreeRules.all().forEach(rule -> findings.addAll(rule.findings(input)));
        return findings;
    }

    private TrackResult track(List<OpenProblem> open, JsonNode before, JsonNode after) {
        RuleInput input = input(before, after);
        return tracker.track(open, findings(input), input);
    }

    private OpenProblem stored(Finding finding, String... causePaths) {
        List<String> paths = causePaths.length == 0 ? finding.causes().stream().map(cause -> cause.pointer()).toList()
                : List.of(causePaths);
        return new OpenProblem(nextId++, finding.ruleId(), finding.subjectKey(), finding.severity(), finding.title(),
                CanonicalJson.parse(CanonicalJson.write(finding.resolveData())), 1, 2, T0, paths);
    }

    private OpenProblem opened(JsonNode before, JsonNode after) {
        TrackResult result = track(List.of(), before, after);
        assertThat(result.opened()).hasSize(1);
        return stored(result.opened().getFirst().finding(),
                ChangeItemPaths.of(result.opened().getFirst().finding()).toArray(String[]::new));
    }

    private static ObjectNode emailMapperChanged(String claim) {
        ObjectNode document = LabSamples.pristine();
        LabSamples.object(document, "/clientScopes/email/protocolMappers/email/config").put("claim.name", claim);
        return document;
    }

    private static ObjectNode emailMapperDeleted() {
        ObjectNode document = LabSamples.pristine();
        LabSamples.object(document, "/clientScopes/email/protocolMappers").remove("email");
        return document;
    }

    @Test
    void theIncidentOpensOneProblem() {
        TrackResult result = track(List.of(), LabSamples.pristine(), LabSamples.incident());

        assertThat(result.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().subjectKey()).isEqualTo("clientScope:roles|realmRole:SALES_MANAGER");
            assertThat(opening.replaces()).isEmpty();
        });
        assertThat(result.resolved()).isEmpty();
        assertThat(result.replaced()).isEmpty();
    }

    @Test
    void anUnrelatedChangeLeavesAnOpenProblemAlone() {
        OpenProblem open = opened(LabSamples.pristine(), LabSamples.incident());
        ObjectNode stillBroken = LabSamples.incident();
        LabSamples.object(stillBroken, "/realm").put("bruteForceProtected", true);

        TrackResult unrelated = track(List.of(open), LabSamples.incident(), stillBroken);

        assertThat(unrelated.opened()).isEmpty();
        assertThat(unrelated.resolved()).isEmpty();
        assertThat(unrelated.stillOpen()).containsExactly(open);
    }

    @Test
    void theFixResolvesTheProblemWithAReasonAndABreakAfterwardsOpensANewOne() {
        OpenProblem open = opened(LabSamples.pristine(), LabSamples.incident());

        TrackResult fixed = track(List.of(open), LabSamples.incident(), LabSamples.pristine());
        assertThat(fixed.resolved()).singleElement().satisfies(closing -> {
            assertThat(closing.problem()).isEqualTo(open);
            assertThat(closing.reason()).isEqualTo("role SALES_MANAGER is no longer in the scope mapping of client scope"
                    + " 'roles', so the scope applies to every user and service account again");
        });
        assertThat(fixed.opened()).isEmpty();

        assertThat(track(List.of(), LabSamples.pristine(), LabSamples.incident()).opened()).hasSize(1);
    }

    @Test
    void theChangeThatFixesAProblemDoesNotReopenIt() {
        OpenProblem deleted = opened(LabSamples.pristine(), LabSamples.rolesMapperDeleted());

        TrackResult result = track(List.of(deleted), LabSamples.rolesMapperDeleted(), LabSamples.pristine());

        assertThat(result.resolved()).extracting(Closing::problem).containsExactly(deleted);
        assertThat(result.opened()).isEmpty();
    }

    @Test
    void aSecondChangeOfAnOpenSubjectReplacesTheProblemAndKeepsTheOriginalState() {
        OpenProblem first = opened(LabSamples.pristine(), emailMapperChanged("mail"));

        TrackResult again = track(List.of(first), emailMapperChanged("mail"), emailMapperChanged("e-mail"));

        assertThat(again.replaced()).extracting(Closing::problem).containsExactly(first);
        assertThat(again.resolved()).isEmpty();
        assertThat(again.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.replaces()).containsExactly(first);
            assertThat(opening.finding().severity()).isEqualTo(Severity.WARNING);
            assertThat(opening.finding().resolveData().at("/before/config/claim.name").asString()).isEqualTo("email");
            OpenProblem second = stored(opening.finding(), "/clientScopes/email/protocolMappers/email");
            assertThat(track(List.of(second), emailMapperChanged("e-mail"), LabSamples.pristine()).resolved())
                    .extracting(Closing::problem).containsExactly(second);
        });
    }

    @Test
    void aChangedMapperThatIsDeletedOpensADangerInsteadOfSendingFixed() {
        OpenProblem changed = opened(LabSamples.pristine(), emailMapperChanged("mail"));

        TrackResult deleted = track(List.of(changed), emailMapperChanged("mail"), emailMapperDeleted());

        assertThat(deleted.resolved()).isEmpty();
        assertThat(deleted.replaced()).extracting(Closing::problem).containsExactly(changed);
        assertThat(deleted.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().severity()).isEqualTo(Severity.DANGER);
            assertThat(opening.finding().title()).isEqualTo("Protocol mapper 'email' was deleted from client scope 'email'");
            assertThat(opening.finding().resolveData().at("/before/config/claim.name").asString()).isEqualTo("email");
        });
    }

    @Test
    void aChangedRolesMapperThatIsDeletedSendsANewDanger() {
        OpenProblem changed = opened(LabSamples.pristine(), LabSamples.rolesMapperChanged());

        TrackResult deleted = track(List.of(changed), LabSamples.rolesMapperChanged(), LabSamples.rolesMapperDeleted());

        assertThat(deleted.resolved()).isEmpty();
        assertThat(deleted.replaced()).extracting(Closing::problem).containsExactly(changed);
        assertThat(deleted.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().subjectKey()).isEqualTo("clientScope:roles|mapper:realm roles");
            assertThat(opening.finding().title()).contains("was deleted");
        });
    }

    @Test
    void aMapperReCreatedWithOtherSettingsFixesTheDeletionAndWarnsAboutTheDifference() {
        OpenProblem deleted = opened(LabSamples.pristine(), emailMapperDeleted());

        TrackResult recreated = track(List.of(deleted), emailMapperDeleted(), emailMapperChanged("mail"));

        assertThat(recreated.resolved()).singleElement().satisfies(closing ->
                assertThat(closing.reason()).contains("exists again").contains("other settings"));
        assertThat(recreated.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().severity()).isEqualTo(Severity.WARNING);
            assertThat(opening.finding().title()).contains("was re-created with other settings");
            assertThat(opening.finding().causes()).isNotEmpty();
        });
    }

    @Test
    void aDeletedClientClosesItsProblemsWithAReason() {
        ObjectNode withoutMapper = LabSamples.pristine();
        LabSamples.object(withoutMapper, "/clients/account-console/protocolMappers").remove("audience resolve");
        OpenProblem mapper = opened(LabSamples.pristine(), withoutMapper);
        ObjectNode clientDeleted = withoutMapper.deepCopy();
        LabSamples.object(clientDeleted, "/clients").remove("account-console");

        TrackResult result = track(List.of(mapper), withoutMapper, clientDeleted);

        assertThat(result.resolved()).singleElement()
                .satisfies(closing -> assertThat(closing.reason()).isEqualTo("client 'account-console' was deleted"));
        assertThat(result.opened()).isEmpty();
    }

    @Test
    void aDeletedScopeReplacesTheProblemsOfItsMappingsWithoutAFixedMail() {
        ObjectNode mapped = LabSamples.pristine();
        LabSamples.addElementSorted(mapped, "/clientScopes/email/scopeMappings/realm", "customer");
        OpenProblem role = opened(LabSamples.pristine(), mapped);
        ObjectNode deleted = mapped.deepCopy();
        LabSamples.object(deleted, "/clientScopes").remove("email");
        LabSamples.removeElement(deleted, "/realmDefaultClientScopes/default", "email");
        deleted.path("clients").properties().forEach(client -> {
            if (client.getValue().path("defaultClientScopes").toString().contains("\"email\"")) {
                LabSamples.removeElement(deleted, "/clients/" + client.getKey() + "/defaultClientScopes", "email");
            }
        });

        TrackResult result = track(List.of(role), mapped, deleted);

        assertThat(result.resolved()).isEmpty();
        assertThat(result.replaced()).extracting(Closing::problem).containsExactly(role);
        assertThat(result.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().subjectKey()).isEqualTo("clientScope:email|deleted");
            assertThat(opening.replaces()).containsExactly(role);
        });
    }

    @Test
    void aRenamedClientMovesItsProblemsInsteadOfClosingThem() {
        OpenProblem removed = opened(LabSamples.pristine(), LabSamples.clientDefaultScopeRemoved());
        Renames renames = Renames.of(Map.of(List.of("clients", "shop-web"), List.of("clients", "shop-portal")));
        ObjectNode renamed = (ObjectNode) renames.rewrite(LabSamples.clientDefaultScopeRemoved());
        LabSamples.object(renamed, "/clients/shop-portal").put("clientId", "shop-portal");

        RuleInput rename = input(LabSamples.clientDefaultScopeRemoved(), renamed, renames);
        TrackResult result = tracker.track(List.of(removed), findings(rename), rename);

        assertThat(result.resolved()).isEmpty();
        assertThat(result.opened()).isEmpty();
        assertThat(result.moved()).singleElement().satisfies(moved -> {
            assertThat(moved.id()).isEqualTo(removed.id());
            assertThat(moved.subjectKey()).isEqualTo("client:shop-portal|defaultScope:roles");
        });
        ObjectNode fixed = (ObjectNode) renames.rewrite(LabSamples.pristine());
        LabSamples.object(fixed, "/clients/shop-portal").put("clientId", "shop-portal");
        OpenProblem moved = result.moved().getFirst();
        assertThat(track(List.of(moved), renamed, fixed).resolved()).extracting(Closing::problem).containsExactly(moved);
    }

    @Test
    void problemsAreKeptOpenWhileTheSectionTheyNeedIsHidden() {
        Rule identityProviders = new FixedRule("idp-rule", Set.of("identityProviders"));
        OpenProblem problem = new OpenProblem(9, "idp-rule", "idp:x", Severity.DANGER, "t", CanonicalJson.parse("{}"), 1, 2,
                T0, List.of());
        RuleInput hidden = input(LabSamples.pristine(), LabSamples.identityProvidersHidden());

        TrackResult result = new ProblemTracker(List.of(identityProviders)).track(List.of(problem), List.of(), hidden);

        assertThat(result.resolved()).isEmpty();
        assertThat(result.stillOpen()).containsExactly(problem);
        RuleInput visible = input(LabSamples.pristine(), LabSamples.bruteForceOn());
        assertThat(new ProblemTracker(List.of(identityProviders)).track(List.of(problem), List.of(), visible).resolved())
                .hasSize(1);
    }

    @Test
    void problemsOfUnknownOrBrokenRulesStayOpenAndABrokenCheckIsANote() {
        OpenProblem unknown = new OpenProblem(7, "pro-rule", "x", Severity.WARNING, "t", CanonicalJson.parse("{}"), 1, 2,
                T0, List.of());
        Rule broken = new FixedRule("broken", Set.of()) {
            @Override
            public Resolution resolve(String subjectKey, JsonNode resolveData, RuleInput input) {
                throw new IllegalStateException("bug");
            }
        };
        OpenProblem brokenProblem = new OpenProblem(8, "broken", "y", Severity.DANGER, "t", CanonicalJson.parse("{}"), 1, 2,
                T0, List.of());

        TrackResult result = new ProblemTracker(List.of(new ScopeMappingRule(), broken))
                .track(List.of(unknown, brokenProblem), List.of(), input(LabSamples.pristine(), LabSamples.pristine()));

        assertThat(result.resolved()).isEmpty();
        assertThat(result.stillOpen()).containsExactly(unknown, brokenProblem);
        assertThat(result.notes()).containsExactly("rule broken could not check problem 8: bug");
    }

    @Test
    void aReplacingFindingComesFromTheRuleAndABrokenMergeFallsBackToTheCarriedOverData() {
        OpenProblem open = new OpenProblem(5, "merging", "s", Severity.WARNING, "first", CanonicalJson.parse("{\"n\":1}"),
                1, 2, T0, List.of());
        Finding newer = new Finding("merging", Severity.WARNING, "s", "second", "why", "fix", List.of(),
                CanonicalJson.parse("{\"n\":2}"));
        RuleInput unchanged = input(LabSamples.pristine(), LabSamples.pristine());
        Rule merging = new FixedRule("merging", Set.of()) {
            @Override
            public Resolution resolve(String subjectKey, JsonNode resolveData, RuleInput input) {
                return Resolution.open();
            }

            @Override
            public Finding replacing(Finding finding, JsonNode openData, RuleInput input) {
                return new Finding(finding.ruleId(), finding.severity(), finding.subjectKey(), "merged", "why", "fix",
                        List.of(), CanonicalJson.parse("{\"n\":3}"));
            }
        };
        Rule broken = new FixedRule("merging", Set.of()) {
            @Override
            public Resolution resolve(String subjectKey, JsonNode resolveData, RuleInput input) {
                return Resolution.open();
            }

            @Override
            public JsonNode carryOver(JsonNode openData, JsonNode newData) {
                return openData;
            }

            @Override
            public Finding replacing(Finding finding, JsonNode openData, RuleInput input) {
                throw new IllegalStateException("bug");
            }
        };

        TrackResult merged = new ProblemTracker(List.of(merging)).track(List.of(open), List.of(newer), unchanged);
        TrackResult fallback = new ProblemTracker(List.of(broken)).track(List.of(open), List.of(newer), unchanged);

        assertThat(merged.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().title()).isEqualTo("merged");
            assertThat(opening.replaces()).containsExactly(open);
        });
        assertThat(fallback.opened()).singleElement().satisfies(opening -> {
            assertThat(opening.finding().title()).isEqualTo("second");
            assertThat(opening.finding().resolveData().path("n").asInt()).isEqualTo(1);
        });
        assertThat(fallback.notes()).containsExactly("rule merging could not merge problem 5 into its replacement: bug");
    }

    @Test
    void ruleIdsMustBeUnique() {
        assertThatThrownBy(() -> new ProblemTracker(List.of(new ScopeMappingRule(), new ScopeMappingRule())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope-mapping");
    }

    private static class FixedRule implements Rule {

        private final String id;
        private final Set<String> sections;

        FixedRule(String id, Set<String> sections) {
            this.id = id;
            this.sections = sections;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public Set<String> sections() {
            return sections;
        }

        @Override
        public List<Finding> findings(RuleInput input) {
            return List.of();
        }

        @Override
        public Resolution resolve(String subjectKey, JsonNode resolveData, RuleInput input) {
            return Resolution.fixed("gone");
        }
    }

    private static final class ChangeItemPaths {

        private ChangeItemPaths() {
        }

        static List<String> of(Finding finding) {
            List<String> paths = new ArrayList<>();
            for (Difference cause : finding.causes()) {
                List<String> path = cause.path();
                String pointer = path.size() > 4 && path.get(2).equals("protocolMappers")
                        ? CanonicalPath.pointer(path.subList(0, 4)) : cause.pointer();
                if (!paths.contains(pointer)) {
                    paths.add(pointer);
                }
            }
            return paths;
        }
    }
}
