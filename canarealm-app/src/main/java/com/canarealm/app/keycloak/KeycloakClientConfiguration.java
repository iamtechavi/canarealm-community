// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import java.net.http.HttpClient;
import java.time.Clock;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class KeycloakClientConfiguration {

    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<JdkClientHttpRequestFactoryBuilder> http11ClientCustomizer() {
        return builder -> builder.withHttpClientCustomizer(client -> client.version(HttpClient.Version.HTTP_1_1));
    }

    @Bean
    ReaderTokenProvider readerTokenProvider(RestClient.Builder builder, KeycloakTarget target, Clock clock) {
        return new ReaderTokenProvider(builder.build(), target, clock);
    }

    @Bean
    KeycloakAdminApi keycloakAdminApi(RestClient.Builder builder, KeycloakTarget target, ReaderTokenProvider tokens) {
        return new RestKeycloakAdminApi(builder.build(), target, tokens);
    }
}
