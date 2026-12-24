// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.describe.ChangeDescriber;
import com.canarealm.core.describe.ChangeItem;
import com.canarealm.core.diff.CanonicalDiff;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.ResourceIndex;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class EventMatcherTest {

    private final EventMatcher matcher = new EventMatcher();

    private static List<ChangeItem> items(JsonNode before, JsonNode after) {
        JsonNode previous = LabSamples.reparse(before);
        JsonNode current = LabSamples.reparse(after);
        return new ChangeDescriber().describe(CanonicalDiff.compare(previous, current), previous, current);
    }

    private static List<String> operations(List<AdminEvent> events) {
        return events.stream().map(event -> event.operationType() + " " + event.resourceType()).toList();
    }

    @Test
    void eachIncidentItemGetsItsOwnEvent() {
        List<List<AdminEvent>> matched = matcher.match(items(LabSamples.pristine(), LabSamples.incident()),
                LabSamples.events("01-break-tokens"), LabSamples.index());

        assertThat(operations(matched.get(0))).containsExactly("CREATE REALM_SCOPE_MAPPING");
        assertThat(operations(matched.get(1))).containsExactly("CREATE REALM_ROLE");
        assertThat(matched.get(0).getFirst().authClientId()).isEqualTo(LabSamples.MASTER_ADMIN_CLI_ID);
    }

    @Test
    void theFixMatchesTheDeleteEventsAndNotTheEarlierCreateEvents() {
        List<AdminEvent> events = new ArrayList<>(LabSamples.events("01-break-tokens"));
        events.addAll(LabSamples.events("02-fix-tokens"));

        List<List<AdminEvent>> matched = matcher.match(items(LabSamples.incident(), LabSamples.pristine()), events,
                LabSamples.index());

        assertThat(operations(matched.get(0))).containsExactly("DELETE REALM_SCOPE_MAPPING");
        assertThat(operations(matched.get(1))).containsExactly("DELETE REALM_ROLE");
    }

    @Test
    void deletingAStillMappedRoleExplainsTheCascadedMappingRemoval() {
        List<List<AdminEvent>> matched = matcher.match(items(LabSamples.incident(), LabSamples.pristine()),
                LabSamples.events("03-delete-mapped-role"), LabSamples.index());

        assertThat(operations(matched.get(0))).containsExactly("DELETE REALM_ROLE");
        assertThat(operations(matched.get(1))).containsExactly("DELETE REALM_ROLE");
    }

    @Test
    void defaultScopeEventsMatchTheirListAndScope() {
        assertThat(operations(matcher.match(items(LabSamples.pristine(), LabSamples.clientDefaultScopeRemoved()),
                LabSamples.events("04-client-default-scope-removed"), LabSamples.index()).getFirst()))
                .containsExactly("DELETE CLIENT_SCOPE_CLIENT_MAPPING");
        assertThat(operations(matcher.match(items(LabSamples.pristine(), LabSamples.realmDefaultScopeRemoved()),
                LabSamples.events("06-realm-default-scope-removed"), LabSamples.index()).getFirst()))
                .containsExactly("DELETE CLIENT_SCOPE");
        List<List<AdminEvent>> moved = matcher.match(items(LabSamples.pristine(), LabSamples.clientScopeMovedToOptional()),
                LabSamples.events("08-client-scope-default-to-optional"), LabSamples.index());
        assertThat(moved.get(0)).singleElement().extracting(AdminEvent::resourcePath).asString().contains("/default-client-scopes/");
        assertThat(moved.get(1)).singleElement().extracting(AdminEvent::resourcePath).asString().contains("/optional-client-scopes/");
    }

    @Test
    void aDeletedMapperIsFoundThroughThePreviousIndexOrItsOwner() {
        List<ChangeItem> deleted = items(LabSamples.pristine(), LabSamples.rolesMapperDeleted());
        List<AdminEvent> events = LabSamples.events("10-mapper-deleted");

        assertThat(matcher.match(deleted, events, LabSamples.index()).getFirst()).hasSize(1);
        assertThat(matcher.match(deleted, events, scopesOnly()).getFirst()).hasSize(1);
        assertThat(matcher.match(items(LabSamples.pristine(), LabSamples.rolesMapperChanged()),
                LabSamples.events("13-mapper-config-changed"), LabSamples.index()).getFirst())
                .extracting(AdminEvent::operationType).containsExactly("UPDATE");
    }

    @Test
    void clientEventsUseTheClientIdOfTheIndex() {
        assertThat(operations(matcher.match(items(LabSamples.pristine(), LabSamples.clientCreated()),
                LabSamples.events("20-client-created"), LabSamples.index()).getFirst())).containsExactly("CREATE CLIENT");
        assertThat(operations(matcher.match(items(LabSamples.clientCreated(), LabSamples.pristine()),
                LabSamples.events("21-client-deleted"), LabSamples.index()).getFirst())).containsExactly("DELETE CLIENT");
        assertThat(operations(matcher.match(items(LabSamples.pristine(), LabSamples.clientRoleMapped()),
                LabSamples.events("22-client-role-scope-mapping-added"), LabSamples.index()).getFirst()))
                .containsExactly("CREATE CLIENT_SCOPE_MAPPING");
    }

    @Test
    void aRealmUpdateWithoutAPathMatchesRealmSettings() {
        assertThat(operations(matcher.match(items(LabSamples.pristine(), LabSamples.bruteForceOn()),
                LabSamples.events("24-realm-setting-changed"), LabSamples.index()).getFirst())).containsExactly("UPDATE REALM");
    }

    @Test
    void unrelatedOrUnknownEventsMatchNothing() {
        List<ChangeItem> incident = items(LabSamples.pristine(), LabSamples.incident());

        assertThat(matcher.match(incident, LabSamples.events("24-realm-setting-changed"), LabSamples.index()))
                .allMatch(List::isEmpty);
        assertThat(matcher.match(incident, LabSamples.events("01-break-tokens"), ResourceIndex.empty()).get(0)).isEmpty();
        assertThat(matcher.match(incident, List.of(), LabSamples.index())).allMatch(List::isEmpty);
    }

    private static ResourceIndex scopesOnly() {
        Map<String, List<String>> paths = new HashMap<>();
        paths.put(LabSamples.ROLES_SCOPE_ID, List.of("clientScopes", "roles"));
        return new ResourceIndex(paths);
    }
}
