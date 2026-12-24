// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class DataDirectoryEnvironmentPostProcessorTest {

    private static String processed(Map<String, Object> properties) {
        return processed(new MapPropertySource("test", properties));
    }

    private static String processed(PropertySource<?> source) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(source);
        new DataDirectoryEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());
        return environment.getProperty("canarealm.data-dir");
    }

    @Test
    void aPlainRelativeFolderBecomesAnAbsolutePath() {
        Path expected = Path.of("").toAbsolutePath().resolve("mydata");

        assertThat(processed(Map.of("canarealm.data-dir", "mydata"))).isEqualTo(expected.toString());
        assertThat(processed(Map.of("canarealm.data-dir", "./mydata"))).isEqualTo(expected.toString());
        assertThat(processed(Map.of("canarealm.data-dir", "other/../mydata "))).isEqualTo(expected.toString());
    }

    @Test
    void anAbsolutePathIsKept() {
        Path absolute = Path.of("").toAbsolutePath().getRoot().resolve("var").resolve("lib").resolve("canarealm");

        assertThat(processed(Map.of("canarealm.data-dir", absolute.toString()))).isEqualTo(absolute.toString());
    }

    @Test
    void theRelaxedEnvironmentVariableFormIsRead() {
        SystemEnvironmentPropertySource variables = new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of("CANAREALM_DATADIR", "x"));

        assertThat(processed(variables)).isEqualTo(Path.of("x").toAbsolutePath().toString());
    }

    @Test
    void nothingIsAddedWithoutADataDirectory() {
        assertThat(processed(Map.of())).isNull();
    }
}
