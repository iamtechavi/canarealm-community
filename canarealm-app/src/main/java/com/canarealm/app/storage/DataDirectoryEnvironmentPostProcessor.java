// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import java.nio.file.Path;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

public class DataDirectoryEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String DATA_DIR = "canarealm.data-dir";

    static final String PROPERTY_SOURCE = "canarealmAbsoluteDataDir";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Binder.get(environment).bind(DATA_DIR, String.class).ifBound(dataDir -> environment.getPropertySources()
                .addFirst(new MapPropertySource(PROPERTY_SOURCE, Map.of(DATA_DIR, absolute(dataDir)))));
    }

    static String absolute(String dataDir) {
        return Path.of(dataDir.strip()).toAbsolutePath().normalize().toString();
    }
}
