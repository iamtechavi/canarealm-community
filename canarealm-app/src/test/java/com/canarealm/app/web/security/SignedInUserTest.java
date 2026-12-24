// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

class SignedInUserTest {

    @Test
    void aKeycloakUserNameWithLineBreaksCannotAddLinesToTheLogOrTheAudit() {
        OidcIdToken token = new OidcIdToken("id-token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("sub", "f1d2", "preferred_username", "ops-admin\r\nProblem 9 was accepted"));
        DefaultOidcUser user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_ADMIN")), token, "sub");
        SignedInUser signedIn = SignedInUser.of(new OAuth2AuthenticationToken(user, user.getAuthorities(), "keycloak"));

        assertThat(signedIn.name()).isEqualTo("ops-admin  Problem 9 was accepted").doesNotContain("\n");
        assertThat(signedIn.display()).isEqualTo("ops-admin  Problem 9 was accepted (Keycloak sign-in)");
    }

    @Test
    void thePasswordUserIsShownByItsName() {
        SignedInUser signedIn = SignedInUser.of(UsernamePasswordAuthenticationToken.authenticated("admin", null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        assertThat(signedIn.display()).isEqualTo("admin (administrator password)");
    }
}
