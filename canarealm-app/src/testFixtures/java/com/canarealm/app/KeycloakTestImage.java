// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app;

public final class KeycloakTestImage {

    public static final String PROPERTY = "canarealm.keycloak-image";

    private KeycloakTestImage() {
    }

    public static String name() {
        String image = System.getProperty(PROPERTY);
        if (image == null || image.isBlank()) {
            throw new IllegalStateException("system property " + PROPERTY + " must name the Keycloak image for the"
                    + " tests (the Gradle task sets it from the property keycloakImage)");
        }
        return image.strip();
    }
}
