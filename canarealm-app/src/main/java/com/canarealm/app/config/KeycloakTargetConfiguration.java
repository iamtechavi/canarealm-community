// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.config;

import com.canarealm.app.realms.ExtraSecrets;
import com.canarealm.app.realms.RealmSettings;
import com.canarealm.core.CanarealmVersion;
import com.canarealm.core.config.KeycloakTarget;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class KeycloakTargetConfiguration {

    @Bean
    KeycloakTarget keycloakTarget(KeycloakProperties properties, ObjectProvider<ExtraSecrets> extra) {
        try {
            List<String> secrets = extra.orderedStream().flatMap(source -> source.secrets().stream()).toList();
            return properties.toTarget().withSecrets(secrets);
        } catch (IllegalArgumentException e) {
            throw new InvalidKeycloakConfigurationException(e);
        }
    }

    public static String startupLine(KeycloakTarget target, RealmSettings settings) {
        return startupLine(target, settings, Optional.empty());
    }

    public static String startupLine(KeycloakTarget target, RealmSettings settings, Optional<String> refusal) {
        String canary = target.canary().hasSecret() ? ", canary client '" + target.canary().clientId() + "'" : "";
        String reader = "reader client '" + target.reader().clientId() + "'"
                + (target.readerInRealm() && (target.readerFollowsRealm() || !settings.several()) ? ""
                        : " of realm " + target.readerRealm());
        String more = settings.more().stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "));
        if (!settings.several() || refusal.isPresent()) {
            String others = !settings.several() ? "" : "; " + (more.isEmpty() ? "canarealm.keycloak.all-realms is on"
                    : "also configured: " + more) + ", not watched: " + refusal.get();
            return CanarealmVersion.displayName() + " configured for realm '" + target.realm() + "' at " + target.url()
                    + " (" + reader + canary + ", check interval " + target.checkInterval() + others + ")";
        }
        String names = settings.listed().stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "));
        String which = settings.allRealms() ? "all realms at " + target.url() + " (first realm '" + target.realm()
                + "', also " + (more.isEmpty() ? "" : more + " and ") + "every realm the reader can list"
                + (settings.exclude().isEmpty() ? "" : ", except " + String.join(", ", settings.exclude())) + ")"
                : settings.listed().size() + " realms at " + target.url() + ": " + names;
        return CanarealmVersion.displayName() + " configured for " + which + " (" + reader + canary
                + ", check interval " + target.checkInterval() + ", at most " + settings.maxRealms() + " realms)";
    }
}
