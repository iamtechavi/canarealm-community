// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.health;

import com.canarealm.app.check.WatchedRealms;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class HealthConfiguration {

    @Bean
    RealmsHealthIndicator realmsHealthIndicator(WatchedRealms realms) {
        return new RealmsHealthIndicator(realms);
    }
}
