// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HealthProbeTest {

    private HttpServer server;
    private final List<String> paths = new ArrayList<>();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        answer("/actuator/health", 200, "{\"groups\":[\"liveness\",\"readiness\"],\"status\":\"UP\"}");
        answer("/actuator/health/liveness", 200, "{\"status\":\"UP\"}");
        answer("/actuator/health/readiness", 503, "{\"status\":\"OUT_OF_SERVICE\"}");
        answer("/down", 503, "{\"status\":\"DOWN\"}");
        answer("/login", 200, "<html>sign in</html>");
        server.createContext("/redirect", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Location", "/login");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void answer(String path, int status, String body) {
        server.createContext(path, exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(bytes);
            }
        });
    }

    private int probe(String path) {
        return HealthProbe.check(Map.of("SERVER_PORT", String.valueOf(server.getAddress().getPort())), path,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void anUpAnswerExitsWithZero() {
        assertThat(probe("/actuator/health")).isZero();
        assertThat(probe("/actuator/health/liveness")).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("/actuator/health is UP");
        assertThat(paths).containsExactly("/actuator/health", "/actuator/health/liveness");
    }

    @Test
    void anythingElseExitsWithOne() {
        assertThat(probe("/actuator/health/readiness")).isEqualTo(1);
        assertThat(probe("/down")).isEqualTo(1);
        assertThat(probe("/login")).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("answered HTTP 503").contains("DOWN");
    }

    @Test
    void aRedirectIsNotFollowed() {
        assertThat(probe("/redirect")).isEqualTo(1);
        assertThat(paths).containsExactly("/redirect");
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("answered HTTP 302");
    }

    @Test
    void aClosedPortExitsWithOne() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        int status = HealthProbe.check(Map.of("SERVER_PORT", String.valueOf(port)), "/actuator/health",
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));

        assertThat(status).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("is not reachable");
    }

    @Test
    void aPathWithoutSlashOrABadPortExitsWithOne() {
        assertThat(probe("actuator/health")).isEqualTo(1);
        int status = HealthProbe.check(Map.of("SERVER_PORT", "tcp://10.0.0.1:8190"), "/actuator/health",
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(status).isEqualTo(1);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("SERVER_PORT must be a port number");
    }

    @Test
    void theAddressAndPortComeFromTheServerSettings() {
        assertThat(HealthProbe.port(null)).isEqualTo(8190);
        assertThat(HealthProbe.port(" 9000 ")).isEqualTo(9000);
        assertThatThrownBy(() -> HealthProbe.port("0")).isInstanceOf(IllegalArgumentException.class);
        assertThat(HealthProbe.host(null)).isEqualTo("127.0.0.1");
        assertThat(HealthProbe.host("0.0.0.0")).isEqualTo("127.0.0.1");
        assertThat(HealthProbe.host("::")).isEqualTo("[::1]");
        assertThat(HealthProbe.host("10.0.0.5")).isEqualTo("10.0.0.5");
        assertThat(HealthProbe.host("fd00::5")).isEqualTo("[fd00::5]");
    }
}
