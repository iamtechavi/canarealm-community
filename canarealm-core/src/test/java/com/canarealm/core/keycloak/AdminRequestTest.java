// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import org.junit.jupiter.api.Test;

class AdminRequestTest {

    private static final URI ADMIN_REALM = URI.create("https://sso.example.com/auth/admin/realms/my%20shop");

    @Test
    void encodesEveryPathSegmentAndQueryValue() {
        AdminRequest request = AdminRequest.of("authentication", "flows", "direct grant", "executions")
                .with("search", "a&b c");

        assertThat(request.relativePath()).isEqualTo("/authentication/flows/direct%20grant/executions");
        assertThat(request.resolve(ADMIN_REALM)).isEqualTo(URI.create(
                "https://sso.example.com/auth/admin/realms/my%20shop/authentication/flows/direct%20grant/executions?search=a%26b%20c"));
    }

    @Test
    void aSlashInsideASegmentStaysInsideTheSegment() {
        assertThat(AdminRequest.of("roles", "a/b").relativePath()).isEqualTo("/roles/a%2Fb");
    }

    @Test
    void theEmptyPathIsTheRealmItself() {
        AdminRequest request = AdminRequest.of();

        assertThat(request.resolve(ADMIN_REALM)).isEqualTo(ADMIN_REALM);
        assertThat(request).hasToString("GET /");
    }

    @Test
    void queryParametersKeepTheirOrderAndLaterValuesReplaceEarlierOnes() {
        AdminRequest request = AdminRequest.of("clients").with("first", 0).with("max", 100).with("first", 100);

        assertThat(request.queryString()).isEqualTo("first=100&max=100");
        assertThat(request).hasToString("GET /clients?first=100&max=100");
    }

    @Test
    void isImmutable() {
        AdminRequest base = AdminRequest.of("roles");
        base.with("max", 1);

        assertThat(base.query()).isEmpty();
    }

    @Test
    void rejectsBlankSegments() {
        assertThatIllegalArgumentException().isThrownBy(() -> AdminRequest.of("clients", " "));
    }

    @Test
    void rejectsDotSegmentsThatAServerWouldResolveToAnotherPath() {
        assertThatIllegalArgumentException().isThrownBy(() -> AdminRequest.of("clients", "c1", "roles", ".."));
        assertThatIllegalArgumentException().isThrownBy(() -> AdminRequest.of("roles", "."));
        assertThat(AdminRequest.of("roles", "...").relativePath()).isEqualTo("/roles/...");
        assertThat(AdminRequest.of("roles", ".hidden").relativePath()).isEqualTo("/roles/.hidden");
    }
}
