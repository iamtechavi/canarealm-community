// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.probe;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class HealthProbe {

    static final String DEFAULT_PATH = "/actuator/health";
    static final int DEFAULT_PORT = 8190;
    private static final int TIMEOUT_MILLIS = 5000;
    private static final int MAX_BODY_BYTES = 8192;

    private HealthProbe() {
    }

    public static void main(String[] args) {
        String path = args.length > 0 ? args[0] : DEFAULT_PATH;
        System.exit(check(System.getenv(), path, System.out, System.err));
    }

    static int check(Map<String, String> environment, String path, PrintStream out, PrintStream err) {
        if (path == null || !path.startsWith("/")) {
            err.println("The health path must start with /, but was " + path);
            return 1;
        }
        int port;
        try {
            port = port(environment.get("SERVER_PORT"));
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            return 1;
        }
        String host = host(environment.get("SERVER_ADDRESS"));
        String url = "http://" + host + ":" + port + path;
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            String body = read(status < 400 ? connection.getInputStream() : connection.getErrorStream());
            connection.disconnect();
            if (status == 200 && body.replace(" ", "").contains("\"status\":\"UP\"")) {
                out.println(url + " is UP");
                return 0;
            }
            err.println(url + " answered HTTP " + status + (body.isBlank() ? "" : ": " + body.strip()));
            return 1;
        } catch (IOException | IllegalArgumentException e) {
            err.println(url + " is not reachable: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return 1;
        }
    }

    static int port(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_PORT;
        }
        int port;
        try {
            port = Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            port = 0;
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("SERVER_PORT must be a port number from 1 to 65535, but was " + value);
        }
        return port;
    }

    static String host(String address) {
        if (address == null || address.isBlank()) {
            return "127.0.0.1";
        }
        String host = address.strip();
        if (host.equals("0.0.0.0")) {
            return "127.0.0.1";
        }
        if (host.equals("::") || host.equals("[::]")) {
            return "[::1]";
        }
        if (host.contains(":") && !host.startsWith("[")) {
            return "[" + host + "]";
        }
        return host;
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (InputStream in = stream) {
            return new String(in.readNBytes(MAX_BODY_BYTES), StandardCharsets.UTF_8);
        }
    }
}
