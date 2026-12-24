// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.http;

import java.time.Duration;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class HttpConfiguration {

    @Bean
    JdkOutboundHttp outboundHttp(HttpClientSettings settings) {
        Duration connect = settings.connectTimeout() == null ? Duration.ofSeconds(5) : settings.connectTimeout();
        Duration read = settings.readTimeout() == null ? Duration.ofSeconds(30) : settings.readTimeout();
        return new JdkOutboundHttp(connect, read);
    }
}
