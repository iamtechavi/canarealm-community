// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.config;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;

public record KeycloakTarget(
        URI url,
        String realm,
        ClientCredentials reader,
        ClientCredentials canary,
        Duration checkInterval) {

    public static final Duration MIN_CHECK_INTERVAL = Duration.ofSeconds(10);

    public KeycloakTarget {
        url = normalizeUrl(url);
        realm = requireText(realm, "realm");
        if (reader == null) {
            throw new IllegalArgumentException("reader client credentials must be set");
        }
        if (!reader.hasSecret()) {
            throw new IllegalArgumentException("clientSecret of client '" + reader.clientId() + "' must not be blank");
        }
        if (canary == null) {
            throw new IllegalArgumentException("canary client credentials must be set");
        }
        if (checkInterval == null) {
            throw new IllegalArgumentException("checkInterval must be set");
        }
        if (checkInterval.compareTo(MIN_CHECK_INTERVAL) < 0) {
            throw new IllegalArgumentException(
                    "checkInterval must be at least " + MIN_CHECK_INTERVAL + ", but was " + checkInterval);
        }
    }

    public URI realmUri() {
        return URI.create(url + "/realms/" + encodePathSegment(realm));
    }

    public URI adminRealmUri() {
        return URI.create(url + "/admin/realms/" + encodePathSegment(realm));
    }

    public record ClientCredentials(String clientId, String clientSecret) {

        public ClientCredentials {
            clientId = requireText(clientId, "clientId");
            clientSecret = optionalSecret(clientSecret, "clientSecret of client '" + clientId + "'");
        }

        public boolean hasSecret() {
            return !clientSecret.isEmpty();
        }

        @Override
        public String toString() {
            return "ClientCredentials[clientId=" + clientId + ", clientSecret=******]";
        }
    }

    private static URI normalizeUrl(URI url) {
        if (url == null) {
            throw new IllegalArgumentException("url must be set");
        }
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!url.isAbsolute() || !(scheme.equals("http") || scheme.equals("https"))) {
            throw new IllegalArgumentException("url must be an absolute http or https URL");
        }
        String authority = url.getRawAuthority() == null ? "" : url.getRawAuthority();
        if (url.getRawUserInfo() != null || authority.contains("@")) {
            throw new IllegalArgumentException("url must not contain credentials (user info)");
        }
        if (url.getHost() == null) {
            throw new IllegalArgumentException(
                    "url must contain a valid host name (letters, digits, '-' and '.'; no '_'), but the host was '"
                            + authority + "'");
        }
        if (url.getRawQuery() != null || url.getRawFragment() != null) {
            throw new IllegalArgumentException("url must not contain a query or fragment");
        }
        String path = url.getRawPath() == null ? "" : url.getRawPath();
        if (Arrays.asList(path.split("/")).contains("realms")) {
            throw new IllegalArgumentException(
                    "url must be the Keycloak base URL such as https://sso.example.com, without /realms/<realm>");
        }
        String text = url.toString();
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '/') {
            end--;
        }
        return end == text.length() ? url : URI.create(text.substring(0, end));
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (!value.strip().equals(value)) {
            throw new IllegalArgumentException(name + " must not start or end with whitespace: '" + value + "'");
        }
        return value;
    }

    private static String optionalSecret(String value, String name) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (!value.strip().equals(value)) {
            throw new IllegalArgumentException(name + " must not start or end with whitespace");
        }
        return value;
    }

    private static String encodePathSegment(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
