// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("canarealm.ui")
public record UiProperties(@DefaultValue Admin admin, @DefaultValue Login login, @DefaultValue Session session,
        @DefaultValue Oidc oidc) {

    public record Admin(@DefaultValue("admin") String username, @DefaultValue("") String password) {

        public Admin {
            username = username == null ? "" : username.strip();
            password = password == null ? "" : password.strip();
        }

        @Override
        public String toString() {
            return "Admin[username=" + username + ", password=" + (password.isEmpty() ? "" : "******") + "]";
        }
    }

    public record Login(@DefaultValue("5") int maxFailures, @DefaultValue("PT1M") Duration lockout,
            @DefaultValue("PT15M") Duration maxLockout) {
    }

    public record Session(@DefaultValue("PT12H") Duration maxLifetime) {
    }

    public record Oidc(@DefaultValue("false") boolean enabled, @DefaultValue("") String issuerUri,
            @DefaultValue("canarealm-ui") String clientId, @DefaultValue("") String clientSecret,
            @DefaultValue("canarealm-admin") String requiredRole, @DefaultValue("") String requiredRoleClient) {

        public Oidc {
            issuerUri = issuerUri == null ? "" : issuerUri.strip();
            clientId = clientId == null ? "" : clientId.strip();
            clientSecret = clientSecret == null ? "" : clientSecret.strip();
            requiredRole = requiredRole == null ? "" : requiredRole.strip();
            requiredRoleClient = requiredRoleClient == null ? "" : requiredRoleClient.strip();
        }

        @Override
        public String toString() {
            return "Oidc[enabled=" + enabled + ", issuerUri=" + issuerUri + ", clientId=" + clientId + ", clientSecret="
                    + (clientSecret.isEmpty() ? "" : "******") + ", requiredRole=" + requiredRole + ", requiredRoleClient="
                    + requiredRoleClient + "]";
        }
    }
}
