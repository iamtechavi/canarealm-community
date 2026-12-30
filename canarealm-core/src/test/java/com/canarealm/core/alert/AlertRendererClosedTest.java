// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.alert;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.rules.Severity;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AlertRendererClosedTest {

    private static final Instant CLOSED = Instant.parse("2026-12-21T08:30:05Z");

    private final AlertRenderer renderer = new AlertRenderer();

    private static ClosedProblem problem(String resolution, String reason) {
        return new ClosedProblem(4, "shop", "Role SALES_MANAGER was added to client scope 'roles'", Severity.WARNING,
                "scope-mapping", "clientScope:roles|realmRole:SALES_MANAGER", resolution, reason, CLOSED);
    }

    @Test
    void anAcceptedProblemGetsAClosedMessageWithItsReason() {
        Alert alert = renderer.closed(problem("accepted", "it was accepted in Canarealm by admin"));

        assertThat(alert.kind()).isEqualTo(NotificationKind.RESOLVED);
        assertThat(alert.subject()).isEqualTo("ACCEPTED realm shop: Role SALES_MANAGER was added to client scope 'roles'");
        assertThat(alert.body()).isEqualTo("""
                ACCEPTED: Role SALES_MANAGER was added to client scope 'roles'

                Realm: shop
                Closed: 2026-12-21 08:30:05 UTC
                Rule: scope-mapping, severity was WARNING

                Closed because it was accepted in Canarealm by admin.

                --\s
                %s, problem 4, rule scope-mapping, subject clientScope:roles|realmRole:SALES_MANAGER
                """.formatted(CanarealmVersion.displayName()));
    }

    @Test
    void theLabelFollowsTheResolution() {
        assertThat(renderer.closed(problem("replaced", "replaced by a newer problem: x")).subject())
                .startsWith("REPLACED realm shop: ");
        assertThat(renderer.closed(problem("fixed", null)).subject()).startsWith("FIXED realm shop: ");
        assertThat(renderer.closed(problem(null, null)).subject()).startsWith("CLOSED realm shop: ");
        assertThat(renderer.closed(problem("fixed", " ")).body()).contains("The problem was closed as fixed.");
    }

    @Test
    void theChatSummaryCarriesTheProblemAndTheReason() {
        ChatSummary chat = renderer.closed(problem("replaced", "replaced by a newer problem: y")).chat();

        assertThat(chat.label()).isEqualTo("REPLACED");
        assertThat(chat.realm()).isEqualTo("shop");
        assertThat(chat.problemId()).isEqualTo(4);
        assertThat(chat.ruleId()).isEqualTo("scope-mapping");
        assertThat(chat.details()).isEmpty();
        assertThat(chat.note()).isEqualTo("Closed because replaced by a newer problem: y.");
        assertThat(chat.time()).isEqualTo(CLOSED);
        assertThat(ChatSummary.fromJson(chat.toJson())).isEqualTo(chat);
    }
}
