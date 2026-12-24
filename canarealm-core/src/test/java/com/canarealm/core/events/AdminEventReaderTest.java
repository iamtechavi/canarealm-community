// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.CanonicalJson;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class AdminEventReaderTest {

    private static final Instant FROM = Instant.ofEpochMilli(1797788500000L);
    private static final Instant TO = Instant.ofEpochMilli(1797788600000L);

    private final List<AdminRequest> requests = new ArrayList<>();

    private KeycloakAdminApi serving(ArrayNode newestFirst) {
        return request -> {
            requests.add(request);
            int first = Integer.parseInt(request.query().get("first"));
            int max = Integer.parseInt(request.query().get("max"));
            ArrayNode page = JsonNodeFactory.instance.arrayNode();
            for (int i = first; i < Math.min(first + max, newestFirst.size()); i++) {
                page.add(newestFirst.get(i));
            }
            return page;
        };
    }

    private static ArrayNode events(int count) {
        ArrayNode events = JsonNodeFactory.instance.arrayNode();
        for (int i = count; i > 0; i--) {
            ObjectNode event = events.addObject();
            event.put("id", "event-" + i);
            event.put("time", 1797788500000L + i);
            event.put("operationType", "UPDATE");
            event.put("resourceType", "REALM_ROLE");
            event.put("resourcePath", "roles/customer");
            event.putObject("authDetails").put("clientId", "c").put("realmId", "r").put("userId", "u").put("ipAddress", "1.2.3.4");
            event.put("representation", "{\"name\":\"customer\"}");
        }
        return events;
    }

    @Test
    void readsTheWindowWithEpochMillisecondsNewestFirstAndReturnsItOldestFirst() {
        EventWindow window = new AdminEventReader(serving((ArrayNode) LabSamples.rawEvents("01-break-tokens"))).read(FROM, TO);

        assertThat(requests).singleElement().hasToString("GET /admin-events?dateFrom=1797788500000&dateTo=1797788600000"
                + "&direction=desc&first=0&max=100");
        assertThat(window.events()).extracting(AdminEvent::resourceType).containsExactly("REALM_ROLE", "REALM_SCOPE_MAPPING");
        assertThat(window.read()).isEqualTo(2);
        assertThat(window.truncated()).isFalse();
        AdminEvent first = window.events().getFirst();
        assertThat(first.authRealmId()).isEqualTo(LabSamples.MASTER_REALM_ID);
        assertThat(first.authClientId()).isEqualTo(LabSamples.MASTER_ADMIN_CLI_ID);
        assertThat(first.authUserId()).isNotBlank();
        assertThat(first.authIpAddress()).isEqualTo("172.29.0.1");
        assertThat(first.time()).isEqualTo(Instant.ofEpochMilli(1797788541823L));
    }

    @Test
    void pagesUntilAShortPageAndDropsDuplicates() {
        ArrayNode all = events(230);
        all.insert(150, all.get(10).deepCopy());

        EventWindow window = new AdminEventReader(serving(all)).read(FROM, TO);

        assertThat(requests).extracting(request -> request.query().get("first")).containsExactly("0", "100", "200");
        assertThat(window.events()).hasSize(230);
        assertThat(window.read()).isEqualTo(231);
        assertThat(window.events().getFirst().id()).isEqualTo("event-1");
    }

    @Test
    void stopsAtTheCapAndSaysSo() {
        EventWindow window = new AdminEventReader(serving(events(1500))).read(FROM, TO);

        assertThat(requests).hasSize(AdminEventReader.MAX_EVENTS / AdminEventReader.PAGE_SIZE + 1);
        assertThat(requests.getLast().query()).containsEntry("first", "1000").containsEntry("max", "1");
        assertThat(window.truncated()).isTrue();
        assertThat(window.events()).hasSize(AdminEventReader.MAX_EVENTS);
        assertThat(window.events().getLast().id()).isEqualTo("event-1500");
    }

    @Test
    void exactlyTheCapIsNotReportedAsTruncated() {
        EventWindow window = new AdminEventReader(serving(events(AdminEventReader.MAX_EVENTS))).read(FROM, TO);

        assertThat(window.truncated()).isFalse();
        assertThat(window.events()).hasSize(AdminEventReader.MAX_EVENTS);
    }

    @Test
    void userEventsAreDroppedAndNoRepresentationIsKept() {
        ArrayNode raw = (ArrayNode) CanonicalJson.parse("""
                [{"id": "1", "time": 10, "operationType": "CREATE", "resourceType": "USER", "resourcePath": "users/u1",
                  "representation": "{\\"email\\":\\"probe.person@example.com\\"}", "authDetails": {}},
                 {"id": "2", "time": 11, "operationType": "CREATE", "resourceType": "REALM_ROLE_MAPPING",
                  "resourcePath": "users/u1/role-mappings/realm", "authDetails": {}},
                 {"id": "3", "time": 12, "operationType": "ACTION", "resourceType": "USER",
                  "resourcePath": "users/u1/reset-password", "authDetails": {}},
                 {"id": "4", "time": 13, "operationType": "DELETE", "resourceType": "GROUP_MEMBERSHIP",
                  "resourcePath": "groups/g1", "authDetails": {}},
                 {"id": "5", "time": 14, "operationType": "UPDATE", "resourceType": "REALM", "authDetails": {}},
                 {"operationType": "UPDATE", "time": 15}]""");

        EventWindow window = new AdminEventReader(serving(raw)).read(FROM, TO);

        assertThat(window.events()).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo("5");
            assertThat(event.resourcePath()).isNull();
            assertThat(event.authClientId()).isNull();
        });
        assertThat(window.events().toString()).doesNotContain("probe.person");
    }

    @Test
    void anAnswerThatIsNoListFailsTheRead() {
        KeycloakAdminApi api = request -> JsonNodeFactory.instance.objectNode();

        assertThatThrownBy(() -> new AdminEventReader(api).read(FROM, TO)).isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("did not return a JSON array");
    }

    @Test
    void theWindowCanBeNarrowedToRecentEvents() {
        EventWindow window = new EventWindow(FROM, TO, LabSamples.events("01-break-tokens"), 2, false);

        assertThat(window.since(Instant.ofEpochMilli(1797788541900L))).extracting(AdminEvent::resourceType)
                .containsExactly("REALM_SCOPE_MAPPING");
        JsonNode ignored = CanonicalJson.parse("{}");
        assertThat(AdminEvent.of(ignored)).isEmpty();
    }
}
