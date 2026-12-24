// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public final class CanarealmVersion {

    public static final String PRODUCT_NAME = "Canarealm";

    public static final String UNKNOWN_VERSION = "unknown";

    static final String RESOURCE_NAME = "canarealm-version.properties";

    private static final String VERSION = loadVersion();

    private CanarealmVersion() {
    }

    public static String version() {
        return VERSION;
    }

    public static String displayName() {
        return PRODUCT_NAME + " " + VERSION;
    }

    private static String loadVersion() {
        try (InputStream in = CanarealmVersion.class.getResourceAsStream(RESOURCE_NAME)) {
            if (in == null) {
                return UNKNOWN_VERSION;
            }
            Properties properties = new Properties();
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            String version = properties.getProperty("version");
            return version == null || version.isBlank() ? UNKNOWN_VERSION : version.strip();
        } catch (IOException e) {
            return UNKNOWN_VERSION;
        }
    }
}
