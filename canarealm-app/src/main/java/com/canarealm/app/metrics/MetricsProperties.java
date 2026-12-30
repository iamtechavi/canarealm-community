// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.metrics;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("canarealm.metrics")
public record MetricsProperties(@DefaultValue("false") boolean enabled, @DefaultValue("") String token) {

    @Override
    public String toString() {
        return "MetricsProperties[enabled=" + enabled + ", token=" + (token == null || token.isEmpty() ? "" : "******")
                + "]";
    }
}
