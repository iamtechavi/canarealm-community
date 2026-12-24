// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.alert.Alert;
import com.canarealm.core.alert.ChatSummary;
import com.canarealm.core.alert.NotificationKind;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.config.KeycloakTarget.ClientCredentials;
import com.canarealm.core.diff.Renames;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.events.AttributedItem;
import com.canarealm.core.events.EventReadStatus;
import com.canarealm.core.events.WhoStatus;
import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAccessDeniedException;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Severity;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.ResourceIndex;
import com.canarealm.core.snapshot.StoredChange;
import com.canarealm.core.snapshot.StoredSnapshot;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class ChangeAnalyzerTest {

    private static final String READER_SECRET = "reader-secret-for-analyzer-tests";
    private static final KeycloakTarget TARGET = new KeycloakTarget(URI.create("http://localhost:8180"), "shop",
            new ClientCredentials("canarealm-reader", READER_SECRET),
            new ClientCredentials("canarealm-canary", "canary-secret-for-analyzer-tests"), Duration.ofMinutes(5));
    private static final Instant BREAK_START = LabSamples.windowStart("01-break-tokens");
    private static final Instant BREAK_END = LabSamples.windowEnd("01-break-tokens");
    private static final Instant FIX_START = LabSamples.windowStart("02-fix-tokens");
    private static final Instant FIX_END = LabSamples.windowEnd("02-fix-tokens");

    private final InMemoryAnalysisStore store = new InMemoryAnalysisStore();
    private final List<AdminRequest> requests = new ArrayList<>();
    private Function<AdminRequest, JsonNode> answer = request -> JsonNodeFactory.instance.arrayNode();
    private final KeycloakAdminApi api = request -> {
        requests.add(request);
        return answer.apply(request);
    };

    private ChangeAnalyzer analyzer(Set<String> channels) {
        return new ChangeAnalyzer(TARGET, new AdminEventReader(api), store, FreeRules.all(), channels,
                Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC));
    }

    private final ChangeAnalyzer analyzer = analyzer(Set.of("mail"));

    private static StoredChange change(long snapshot, JsonNode before, JsonNode after, Instant capturedAt) {
        CanonicalSnapshot previous = CanonicalSnapshot.of(before);
        CanonicalSnapshot current = CanonicalSnapshot.of(after);
        return new StoredChange(1, snapshot + 10, capturedAt.minusMillis(300), snapshot, snapshot - 1, capturedAt,
                new StoredSnapshot(snapshot - 1, 1, capturedAt.minusSeconds(60), previous.hash()), previous.json(),
                current.json(), LabSamples.index());
    }

    private static JsonNode serving(String... steps) {
        ArrayNode events = JsonNodeFactory.instance.arrayNode();
        for (String step : steps) {
            LabSamples.rawEvents(step).forEach(events::add);
        }
        return events;
    }

    private ChangeAnalysis breakTokens() {
        answer = request -> serving("01-break-tokens");
        store.lastCheckStart(BREAK_START.minusSeconds(5));
        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END.plusMillis(200)));
        assertThat(summary).isEqualTo("2 change items, admin events read, problems opened 1, resolved 0");
        return store.saved().getLast();
    }

    @Test
    void theFirstSnapshotOnlyStoresItsResourceIndex() {
        CanonicalSnapshot first = CanonicalSnapshot.of(LabSamples.pristine());
        StoredChange baseline = new StoredChange(1, 1, BREAK_START, 1, null, BREAK_START, null, null, first.json(),
                LabSamples.index());

        assertThat(analyzer.changeStored(baseline)).isNull();
        assertThat(store.indexes()).containsKey(1L);
        assertThat(store.saved()).isEmpty();
        assertThat(requests).isEmpty();
    }

    @Test
    void theIncidentOpensOneDangerProblemWithAMailThatNamesTheChangeAndWhoMadeIt() {
        ChangeAnalysis analysis = breakTokens();

        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.query()).containsEntry("dateFrom",
                    String.valueOf(BREAK_START.minusSeconds(5).minus(ChangeAnalyzer.EVENTS_BEFORE).toEpochMilli()));
            assertThat(request.query()).containsEntry("dateTo",
                    String.valueOf(BREAK_END.plusMillis(200).plus(ChangeAnalyzer.EVENTS_AFTER).toEpochMilli()));
        });
        assertThat(analysis.adminEvents()).isEqualTo(EventReadStatus.READ);
        assertThat(analysis.items()).extracting(AttributedItem::who).containsOnly(WhoStatus.FOUND);
        assertThat(analysis.items()).extracting(AttributedItem::seq).containsExactly(1, 2);
        assertThat(analysis.opened()).singleElement().satisfies(problem -> {
            assertThat(problem.finding().severity()).isEqualTo(Severity.DANGER);
            assertThat(problem.itemSeqs()).containsExactly(1);
            assertThat(problem.notifications()).singleElement().satisfies(notification -> {
                assertThat(notification.channel()).isEqualTo("mail");
                Alert alert = notification.alert();
                assertThat(alert.kind()).isEqualTo(NotificationKind.OPENED);
                assertThat(alert.subject()).isEqualTo("DANGER realm shop: Role SALES_MANAGER was added to client scope 'roles'");
                assertThat(alert.body())
                        .contains("Realm: shop at http://localhost:8180")
                        .contains("snapshot 2 (previous snapshot 1), change 1")
                        .contains("What changed\n- Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'\n"
                                + "  Who: added at 2026-12-20 17:42:21 UTC by an administrator of another realm (usually the"
                                + " master realm), through client id " + LabSamples.MASTER_ADMIN_CLI_ID)
                        .contains("\n    Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping\n")
                        .contains(", problem " + Alert.PROBLEM_ID + ", rule scope-mapping, subject")
                        .contains("Why it matters\nClient scope 'roles' had no role scope mappings")
                        .contains("How to fix\nRemove role SALES_MANAGER")
                        .contains("Other changes in the same snapshot\n- Realm role SALES_MANAGER was created")
                        .doesNotContain("172.29.0.1", "b0c97eea", READER_SECRET, "representation");
            });
        });
    }

    @Test
    void theIncidentAlertCarriesAShortChatSummary() {
        ChatSummary chat = breakTokens().opened().getFirst().notifications().getFirst().alert().chat();

        assertThat(chat.label()).isEqualTo("DANGER");
        assertThat(chat.realm()).isEqualTo("shop");
        assertThat(chat.title()).isEqualTo("Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(chat.detailsTitle()).isEqualTo("What changed");
        assertThat(chat.details()).containsExactly(
                "Role SALES_MANAGER was added to the realm scope mapping of client scope 'roles'");
        assertThat(chat.who()).startsWith("added at 2026-12-20 17:42:21 UTC by an administrator of another realm");
        assertThat(chat.why()).startsWith("Client scope 'roles' had no role scope mappings").hasSizeLessThanOrEqualTo(600);
        assertThat(chat.fix()).startsWith("Remove role SALES_MANAGER").hasSizeLessThanOrEqualTo(800);
        assertThat(chat.cause()).isNull();
        assertThat(chat.ruleId()).isEqualTo("scope-mapping");
        assertThat(chat.problemId()).isZero();
        assertThat(chat.forProblem(5).problemId()).isEqualTo(5);
        assertThat(ChatSummary.fromJson(chat.toJson())).isEqualTo(chat);
        assertThat(chat.toJson()).doesNotContain("172.29.0.1", "b0c97eea", READER_SECRET);
    }

    @Test
    void theFixedAlertCarriesAShortChatSummary() {
        breakTokens();
        answer = request -> serving("01-break-tokens", "02-fix-tokens");
        store.lastCheckStart(FIX_START.minusSeconds(5));
        analyzer.changeStored(change(3, LabSamples.incident(), LabSamples.pristine(), FIX_END.plusMillis(200)));

        ChatSummary chat = store.saved().getLast().resolved().getFirst().notifications().getFirst().alert().chat();

        assertThat(chat.label()).isEqualTo("FIXED");
        assertThat(chat.problemId()).isEqualTo(1);
        assertThat(chat.details()).first().asString().startsWith("Role SALES_MANAGER was removed");
        assertThat(chat.note()).startsWith("Closed because role SALES_MANAGER is no longer in the scope mapping");
        assertThat(chat.who()).startsWith("removed at ");
    }

    @Test
    void theFixResolvesTheProblemWithAFixedMail() {
        breakTokens();
        requests.clear();
        answer = request -> serving("01-break-tokens", "02-fix-tokens");
        store.lastCheckStart(FIX_START.minusSeconds(5));

        String summary = analyzer.changeStored(change(3, LabSamples.incident(), LabSamples.pristine(), FIX_END.plusMillis(200)));

        assertThat(summary).isEqualTo("2 change items, admin events read, problems opened 0, resolved 1");
        ChangeAnalysis fix = store.saved().getLast();
        assertThat(fix.items()).allSatisfy(item -> assertThat(item.events()).singleElement()
                .satisfies(event -> assertThat(event.operationType()).isEqualTo("DELETE")));
        assertThat(fix.resolved()).singleElement().satisfies(resolved -> {
            assertThat(resolved.problem().subjectKey()).isEqualTo("clientScope:roles|realmRole:SALES_MANAGER");
            Alert alert = resolved.notifications().getFirst().alert();
            assertThat(alert.kind()).isEqualTo(NotificationKind.RESOLVED);
            assertThat(alert.subject()).isEqualTo("FIXED realm shop: Role SALES_MANAGER was added to client scope 'roles'");
            assertThat(alert.body())
                    .contains("snapshot 3 (previous snapshot 2), change 2")
                    .contains("Opened: 2026-12-21 10:00:00 UTC, snapshot 2, change 1")
                    .contains("Closed because role SALES_MANAGER is no longer in the scope mapping of client scope 'roles'")
                    .contains("What changed\n- Role SALES_MANAGER was removed from the realm scope mapping of client scope 'roles'\n"
                            + "  Who: removed at ")
                    .contains("    Admin event: DELETE REALM_SCOPE_MAPPING")
                    .contains(", problem 1, rule scope-mapping")
                    .contains("Other changes in the same snapshot\n- Realm role SALES_MANAGER was deleted");
        });
        assertThat(store.openProblems(1)).isEmpty();
    }

    @Test
    void aFixNoteComesFirstInTheReasonOfTheFixedProblemAndItsAlert() {
        breakTokens();
        answer = request -> serving("01-break-tokens", "02-fix-tokens");
        store.lastCheckStart(FIX_START.minusSeconds(5));
        List<Long> asked = new ArrayList<>();
        ChangeAnalyzer noting = new ChangeAnalyzer(TARGET, new AdminEventReader(api), store, FreeRules.all(),
                Set.of("mail"), Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC), Set.of(),
                (change, problem) -> {
                    asked.add(problem.id());
                    return Optional.of("it was undone in Canarealm by admin (administrator password),\nundo 1");
                });

        noting.changeStored(change(3, LabSamples.incident(), LabSamples.pristine(), FIX_END.plusMillis(200)));

        assertThat(asked).containsExactly(1L);
        assertThat(store.saved().getLast().resolved()).singleElement().satisfies(resolved -> {
            assertThat(resolved.reason()).isEqualTo("it was undone in Canarealm by admin (administrator password), undo 1;"
                    + " role SALES_MANAGER is no longer in the scope mapping of client scope 'roles', so the scope applies"
                    + " to every user and service account again");
            assertThat(resolved.notifications().getFirst().alert().body()).contains("Closed because it was undone in"
                    + " Canarealm by admin (administrator password), undo 1; role SALES_MANAGER is no longer");
        });
    }

    @Test
    void aFailingFixNoteLeavesTheReasonAsItIs() {
        breakTokens();
        answer = request -> serving("01-break-tokens", "02-fix-tokens");
        store.lastCheckStart(FIX_START.minusSeconds(5));
        ChangeAnalyzer noting = new ChangeAnalyzer(TARGET, new AdminEventReader(api), store, FreeRules.all(),
                Set.of("mail"), Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC), Set.of(),
                (change, problem) -> {
                    throw new IllegalStateException("broken");
                });

        noting.changeStored(change(3, LabSamples.incident(), LabSamples.pristine(), FIX_END.plusMillis(200)));

        assertThat(store.saved().getLast().resolved()).singleElement().satisfies(resolved -> assertThat(resolved.reason())
                .isEqualTo("role SALES_MANAGER is no longer in the scope mapping of client scope 'roles', so the scope"
                        + " applies to every user and service account again"));
    }

    @Test
    void anotherChangeWhileTheProblemIsOpenSendsNothingNew() {
        breakTokens();
        ObjectNode stillBroken = LabSamples.incident();
        LabSamples.object(stillBroken, "/realm").put("bruteForceProtected", true);
        answer = request -> serving("24-realm-setting-changed");

        String summary = analyzer.changeStored(change(3, LabSamples.incident(), stillBroken, BREAK_END.plusSeconds(60)));

        assertThat(summary).isEqualTo("1 change item, admin events read, problems opened 0, resolved 0");
        assertThat(store.openProblems(1)).hasSize(1);
    }

    @Test
    void withAdminEventsOffNoEventsAreReadAndWhoIsUnknown() {
        ObjectNode before = LabSamples.pristine();
        LabSamples.object(before, "/realm").put("adminEventsEnabled", false);
        ObjectNode after = LabSamples.incident();
        LabSamples.object(after, "/realm").put("adminEventsEnabled", false);

        String summary = analyzer.changeStored(change(2, before, after, BREAK_END));

        assertThat(summary).startsWith("2 change items, admin events off");
        assertThat(requests).isEmpty();
        ChangeAnalysis analysis = store.saved().getLast();
        assertThat(analysis.items()).extracting(AttributedItem::who).containsOnly(WhoStatus.EVENTS_OFF);
        assertThat(analysis.opened().getFirst().notifications().getFirst().alert().body())
                .contains("Who: unknown, admin events are off in this realm");
    }

    @Test
    void aReaderWithoutViewEventsIsReportedAsSuch() {
        answer = request -> {
            throw new KeycloakAccessDeniedException(request);
        };

        assertThat(analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END)))
                .startsWith("2 change items, admin events denied, problems opened 1");
        assertThat(store.saved().getLast().items()).extracting(AttributedItem::who).containsOnly(WhoStatus.NOT_READABLE);
        assertThat(store.saved().getLast().items().getFirst().whoLines()).containsExactly(
                "Who: unknown, Canarealm cannot read admin events (the reader needs the realm-management role view-events)");
    }

    @Test
    void aFailedEventReadIsANoteWithoutSecretsAndTheProblemIsStillOpened() {
        answer = request -> {
            throw new KeycloakApiException("Keycloak is not reachable, client_secret=" + READER_SECRET);
        };

        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END));

        assertThat(summary).contains("admin events failed, problems opened 1").contains("admin events could not be read")
                .doesNotContain(READER_SECRET);
        assertThat(store.saved().getLast().note()).doesNotContain(READER_SECRET);
        assertThat(store.saved().getLast().items()).extracting(AttributedItem::who).containsOnly(WhoStatus.FAILED);
    }

    @Test
    void anEmptyWindowSaysNoEventWasFound() {
        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END));

        assertThat(summary).startsWith("2 change items, admin events read");
        assertThat(store.saved().getLast().items().getFirst().whoLines().getFirst())
                .startsWith("Who: unknown, no matching admin event was found");
    }

    @Test
    void eventsAfterTheLastCheckArePreferredOverEventsInTheSafetyMargin() {
        Instant lastCheck = Instant.parse("2026-12-21T09:59:00Z");
        ArrayNode events = JsonNodeFactory.instance.arrayNode();
        events.add(updateRealm("old", lastCheck.minusSeconds(20)));
        events.add(updateRealm("new", lastCheck.plusSeconds(10)));
        answer = request -> events;
        store.lastCheckStart(lastCheck);

        analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.bruteForceOn(), lastCheck.plusSeconds(20)));

        assertThat(store.saved().getLast().items().getFirst().events()).extracting(event -> event.id())
                .containsExactly("new");
    }

    @Test
    void withoutAChannelProblemsAreStoredButNothingIsQueued() {
        answer = request -> serving("01-break-tokens");

        analyzer(Set.of()).changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END));

        assertThat(store.saved().getLast().opened()).singleElement()
                .satisfies(problem -> assertThat(problem.notifications()).isEmpty());
    }

    @Test
    void aPermissionChangeNeedsNoAdminEvents() {
        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.identityProvidersHidden(), BREAK_END));

        assertThat(summary).isEqualTo("1 change item, admin events skipped, problems opened 0, resolved 0");
        assertThat(requests).isEmpty();
        assertThat(store.saved().getLast().items()).singleElement()
                .satisfies(item -> assertThat(item.who()).isEqualTo(WhoStatus.NOT_APPLICABLE));
    }

    @Test
    void aNewSnapshotFormatIsANewBaselineWithoutRules() {
        ObjectNode upgraded = LabSamples.incident();
        upgraded.put("format", 2);

        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), upgraded, BREAK_END));

        assertThat(summary).startsWith("1 change item, admin events skipped, problems opened 0, resolved 0")
                .contains("new baseline");
        assertThat(requests).isEmpty();
    }

    @Test
    void aBrokenStoreIsReportedAndRecordedWithoutSecrets() {
        store.failSaveWith(new IllegalStateException("insert failed for " + READER_SECRET));

        String summary = analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END));

        assertThat(summary).startsWith("analysis failed (attempt 1 of 5, retried at the next check): insert failed for ")
                .doesNotContain(READER_SECRET);
        assertThat(store.failures()).singleElement().satisfies(failure -> {
            assertThat(failure.changeId()).isEqualTo(1L);
            assertThat(failure.error()).doesNotContain(READER_SECRET);
        });
        assertThat(store.indexes()).containsKey(2L);
    }

    @Test
    void thePreviousIndexFindsTheEventsOfDeletedResources() {
        store.saveResourceIndex(1, LabSamples.index());
        answer = request -> serving("21-client-deleted");
        CanonicalSnapshot before = CanonicalSnapshot.of(LabSamples.clientCreated());
        StoredChange deleted = new StoredChange(1, 11, BREAK_END, 2, 1L, BREAK_END,
                new StoredSnapshot(1, 1, BREAK_START, before.hash()), before.json(),
                CanonicalSnapshot.of(LabSamples.pristine()).json(), ResourceIndex.empty());
        store.lastCheckStart(LabSamples.windowStart("21-client-deleted").minusSeconds(1));

        analyzer.changeStored(deleted);

        assertThat(store.saved().getLast().items()).singleElement().satisfies(item -> {
            assertThat(item.item().sentence()).isEqualTo("Client 'partner-portal' was deleted");
            assertThat(item.who()).isEqualTo(WhoStatus.FOUND);
        });
    }

    @Test
    void aFailedAnalysisIsRetriedAtTheNextCheckSoTheAlertIsNotLost() {
        answer = request -> serving("01-break-tokens");
        StoredChange incident = change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END.plusMillis(200));
        store.remember(incident);
        store.failSaveWith(new IllegalStateException("database unavailable"), 1);

        assertThat(analyzer.changeStored(incident)).startsWith("analysis failed (attempt 1 of 5");
        assertThat(store.openProblems(1)).isEmpty();

        String retried = analyzer.pending(1);

        assertThat(retried).isEqualTo("change 1 analysed again: 2 change items, admin events read, problems opened 1,"
                + " resolved 0");
        assertThat(store.saved().getLast().opened()).singleElement()
                .satisfies(problem -> assertThat(problem.notifications()).hasSize(1));
        assertThat(analyzer.pending(1)).isNull();
    }

    @Test
    void aNewChangeWaitsForAnEarlierChangeThatIsNotAnalysedYet() {
        answer = request -> serving("01-break-tokens", "02-fix-tokens");
        StoredChange incident = change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END.plusMillis(200));
        StoredChange fix = change(3, LabSamples.incident(), LabSamples.pristine(), FIX_END.plusMillis(200));
        store.remember(incident);
        store.remember(fix);
        store.failSaveWith(new IllegalStateException("database unavailable"), 1);
        analyzer.changeStored(incident);

        assertThat(analyzer.changeStored(fix)).startsWith("analysis postponed: change 1 is not analysed yet");

        String retried = analyzer.pending(1);
        assertThat(retried).contains("change 1 analysed again: 2 change items, admin events read, problems opened 1")
                .contains("change 2 analysed again: 2 change items, admin events read, problems opened 0, resolved 1");
        assertThat(store.saved()).extracting(ChangeAnalysis::changeId).containsExactly(1L, 2L);
        assertThat(store.openProblems(1)).isEmpty();
    }

    @Test
    void anAnalysisThatKeepsFailingIsGivenUpAfterFiveAttempts() {
        StoredChange incident = change(2, LabSamples.pristine(), LabSamples.incident(), BREAK_END);
        store.remember(incident);
        store.failSaveWith(new IllegalStateException("value too long"));

        analyzer.changeStored(incident);
        String last = null;
        for (int i = 2; i <= ChangeAnalyzer.MAX_ATTEMPTS; i++) {
            last = analyzer.pending(1);
        }

        assertThat(last).isEqualTo("analysis failed again for change 1 and was given up after 5 attempts: value too long");
        assertThat(analyzer.pending(1)).isNull();
    }

    @Test
    void acceptedProblemsAreClosedWithoutAMail() {
        breakTokens();
        ChangeAnalyzer accepting = new ChangeAnalyzer(TARGET, new AdminEventReader(api), store, FreeRules.all(),
                Set.of("mail"), Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC), Set.of(1L, 99L));

        assertThat(accepting.pending(1)).isEqualTo("problems accepted and closed: [1]");
        assertThat(store.openProblems(1)).isEmpty();
        assertThat(accepting.pending(1)).isNull();
    }

    @Test
    void changesMadeWhileAdminEventsWereOffSaySo() {
        ObjectNode before = LabSamples.pristine();
        LabSamples.object(before, "/realm").put("adminEventsEnabled", false);

        analyzer.changeStored(change(2, before, LabSamples.incident(), BREAK_END));

        assertThat(store.saved().getLast().items()).extracting(AttributedItem::who).containsOnly(WhoStatus.EVENTS_WERE_OFF);
        assertThat(store.saved().getLast().items().getFirst().whoLines())
                .containsExactly("Who: unknown, admin events were off in this realm when the change was made");
    }

    @Test
    void aRenamedClientIsOneItemAndKeepsItsOpenProblem() {
        answer = request -> JsonNodeFactory.instance.arrayNode();
        analyzer.changeStored(change(2, LabSamples.pristine(), LabSamples.clientDefaultScopeRemoved(), BREAK_END));
        assertThat(store.openProblems(1)).singleElement().extracting(problem -> problem.subjectKey())
                .isEqualTo("client:shop-web|defaultScope:roles");
        Renames rename = Renames.of(Map.of(List.of("clients", "shop-web"), List.of("clients", "shop-portal")));
        ObjectNode renamed = (ObjectNode) rename.rewrite(LabSamples.clientDefaultScopeRemoved());
        LabSamples.object(renamed, "/clients/shop-portal").put("clientId", "shop-portal");
        Map<String, List<String>> paths = new HashMap<>();
        LabSamples.index().paths().forEach((id, path) -> paths.put(id, rename.apply(path)));
        store.saveResourceIndex(2, LabSamples.index());
        CanonicalSnapshot before = CanonicalSnapshot.of(LabSamples.clientDefaultScopeRemoved());
        StoredChange renaming = new StoredChange(1, 13, BREAK_END, 3, 2L, BREAK_END.plusSeconds(60),
                new StoredSnapshot(2, 1, BREAK_END, before.hash()), before.json(), CanonicalSnapshot.of(renamed).json(),
                new ResourceIndex(paths));

        String summary = analyzer.changeStored(renaming);

        assertThat(summary).startsWith("1 change item, admin events read, problems opened 0, resolved 0, moved 1");
        assertThat(store.saved().getLast().items()).singleElement()
                .satisfies(item -> assertThat(item.item().sentence()).isEqualTo("Client 'shop-web' was renamed to 'shop-portal'"));
        assertThat(store.openProblems(1)).singleElement().extracting(problem -> problem.subjectKey())
                .isEqualTo("client:shop-portal|defaultScope:roles");
    }

    private static ObjectNode updateRealm(String id, Instant time) {
        ObjectNode event = JsonNodeFactory.instance.objectNode();
        event.put("id", id);
        event.put("time", time.toEpochMilli());
        event.put("operationType", "UPDATE");
        event.put("resourceType", "REALM");
        event.putObject("authDetails").put("realmId", LabSamples.MASTER_REALM_ID).put("clientId", "c");
        return event;
    }

    @Test
    void storedResolveDataSurvivesTheDatabase() {
        breakTokens();

        assertThat(CanonicalJson.write(store.openProblems(1).getFirst().resolveData()))
                .isEqualTo("{\"kind\":\"role\",\"role\":\"SALES_MANAGER\",\"scope\":\"roles\"}");
        assertThat(store.openProblems(1).getFirst().causePaths()).containsExactly("/clientScopes/roles/scopeMappings/realm");
    }
}
