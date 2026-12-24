// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.lab.LabSamples;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WhoLineTest {

    @Test
    void anAdminOfAnotherRealmIsNamedByItsIdsAndThePathByNames() {
        AdminEvent event = LabSamples.events("01-break-tokens").getFirst();

        assertThat(WhoLine.lines(event, LabSamples.index())).containsExactly(
                "Who: added at 2026-12-20 17:42:21 UTC by an administrator of another realm (usually the master realm),"
                        + " through client id " + LabSamples.MASTER_ADMIN_CLI_ID + " (realm id " + LabSamples.MASTER_REALM_ID
                        + ")",
                "  Admin event: CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping");
    }

    @Test
    void aClientOfTheWatchedRealmIsNamedByItsClientIdAndNoUserDataIsShown() {
        AdminEvent event = new AdminEvent("e", Instant.parse("2026-12-21T09:00:00Z"), "UPDATE", "REALM", null,
                LabSamples.REALM_ID, "6b897c0c-c64a-4c66-b859-4de1b9181b8d", "user-uuid", "10.0.0.7");

        String line = String.join("\n", WhoLine.lines(event, LabSamples.index()));

        assertThat(line).isEqualTo("Who: changed at 2026-12-21 09:00:00 UTC by client 'shop-web' of this realm\n"
                + "  Admin event: UPDATE REALM on the realm settings");
        assertThat(line).doesNotContain("user-uuid", "10.0.0.7");
        AdminEvent unknownClient = new AdminEvent("e", event.time(), "UPDATE", null, "roles/x", LabSamples.REALM_ID,
                "unknown-uuid", null, null);
        assertThat(WhoLine.describe(unknownClient, LabSamples.index())).endsWith("by client unknown-uuid of this realm");
        AdminEvent noCaller = new AdminEvent("e", event.time(), "UPDATE", null, "roles/x", null, null, null, null);
        assertThat(WhoLine.describe(noCaller, LabSamples.index())).endsWith("by an unknown caller");
    }

    @Test
    void resourcePathsAreShownWithNamesInsteadOfIds() {
        String scopeId = LabSamples.ROLES_SCOPE_ID;

        assertThat(WhoLine.readablePath("client-scopes/" + scopeId + "/protocol-mappers/models/unknown-mapper",
                LabSamples.index())).isEqualTo("client scope 'roles' > protocol mapper 'unknown-mapper'");
        assertThat(WhoLine.readablePath("default-default-client-scopes/" + scopeId, LabSamples.index()))
                .isEqualTo("realm default client scope 'roles'");
        assertThat(WhoLine.readablePath("roles/SALES_MANAGER", LabSamples.index())).isEqualTo("role SALES_MANAGER");
        assertThat(WhoLine.readablePath("events/config", LabSamples.index())).isEqualTo("events > config");
    }

    @Test
    void theShortActorNamesOnlyWhoActedAndTheEventTextHasNoLabel() {
        AdminEvent master = LabSamples.events("01-break-tokens").getFirst();
        AdminEvent shopWeb = new AdminEvent("e", master.time(), "UPDATE", "REALM", null, LabSamples.REALM_ID,
                "6b897c0c-c64a-4c66-b859-4de1b9181b8d", "user-uuid", "10.0.0.7");
        AdminEvent unknownClient = new AdminEvent("e", master.time(), "UPDATE", null, "roles/x", LabSamples.REALM_ID,
                "unknown-uuid", null, null);
        AdminEvent noCaller = new AdminEvent("e", master.time(), "UPDATE", null, "roles/x", null, null, null, null);

        assertThat(WhoLine.shortActor(master, LabSamples.index())).isEqualTo("an administrator of another realm");
        assertThat(WhoLine.shortActor(shopWeb, LabSamples.index())).isEqualTo("client 'shop-web' of this realm");
        assertThat(WhoLine.shortActor(unknownClient, LabSamples.index())).isEqualTo("a client of this realm");
        assertThat(WhoLine.shortActor(noCaller, LabSamples.index())).isEqualTo("an unknown caller");
        assertThat(WhoLine.eventText(master, LabSamples.index()))
                .isEqualTo("CREATE REALM_SCOPE_MAPPING on client scope 'roles' > realm scope mapping");
    }
}
