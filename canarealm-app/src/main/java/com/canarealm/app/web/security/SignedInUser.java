// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import com.canarealm.core.describe.Names;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

public record SignedInUser(String name, String method) {

    public static final String PASSWORD = "administrator password";
    public static final String KEYCLOAK = "Keycloak sign-in";

    public static SignedInUser of(Authentication authentication) {
        if (authentication == null || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()) {
            return null;
        }
        if (authentication.getPrincipal() instanceof OidcUser user) {
            String name = user.getPreferredUsername() != null ? user.getPreferredUsername() : user.getSubject();
            return new SignedInUser(Names.plain(name), KEYCLOAK);
        }
        return new SignedInUser(Names.plain(authentication.getName()), PASSWORD);
    }

    public String display() {
        return name + " (" + method + ")";
    }
}
