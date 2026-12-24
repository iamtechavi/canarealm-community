// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.core.keycloak.AdminRequest;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.keycloak.KeycloakApiException;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@SpringBootTest(properties = {
        "canarealm.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:keycloak-http-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "spring.http.clients.read-timeout=1s",
        "canarealm.keycloak.realm=shop",
        "canarealm.keycloak.reader.client-secret=reader-secret-for-tests",
        "canarealm.keycloak.canary.client-secret=canary-secret-for-tests"})
class KeycloakHttpClientIT {

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final HttpServer KEYCLOAK = start();

    @Autowired
    private KeycloakAdminApi api;

    private record Received(String method, String path, String protocol, Headers headers) {
    }

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        registry.add("canarealm.keycloak.url", () -> "http://127.0.0.1:" + KEYCLOAK.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        KEYCLOAK.stop(0);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", KeycloakHttpClientIT::answer);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        RECEIVED.add(new Received(exchange.getRequestMethod(), path, exchange.getProtocol(), exchange.getRequestHeaders()));
        switch (path) {
            case "/realms/shop/protocol/openid-connect/token" ->
                    respond(exchange, 200, "{\"access_token\":\"t1\",\"expires_in\":300}");
            case "/admin/realms/shop" -> respond(exchange, 200, "{\"realm\":\"shop\"}");
            case "/admin/realms/shop/clients" -> {
                exchange.getResponseHeaders().add("Location", "/moved");
                respond(exchange, 302, "");
            }
            case "/admin/realms/shop/roles" -> {
                try {
                    Thread.sleep(3000);
                    respond(exchange, 200, "[]");
                } catch (InterruptedException | IOException ignored) {
                    exchange.close();
                }
            }
            default -> respond(exchange, 404, "{}");
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Test
    void theApplicationsClientSpeaksHttp11AndReusesTheReaderToken() {
        JsonNode realm = api.get(AdminRequest.of());
        api.get(AdminRequest.of());

        assertThat(realm.path("realm").stringValue()).isEqualTo("shop");
        assertThat(RECEIVED).filteredOn(request -> request.path().endsWith("/token")).singleElement().satisfies(token -> {
            assertThat(token.method()).isEqualTo("POST");
            assertThat(token.headers().getFirst("Authorization")).startsWith("Basic ");
        });
        assertThat(RECEIVED).filteredOn(request -> request.path().equals("/admin/realms/shop")).hasSize(2)
                .allSatisfy(get -> assertThat(get.headers().getFirst("Authorization")).isEqualTo("Bearer t1"));
        assertThat(RECEIVED).allSatisfy(request -> {
            assertThat(request.protocol()).isEqualTo("HTTP/1.1");
            assertThat(request.headers().containsKey("Upgrade")).isFalse();
            assertThat(request.headers().containsKey("HTTP2-Settings")).isFalse();
        });
    }

    @Test
    void aRedirectIsNotFollowed() {
        assertThatThrownBy(() -> api.get(AdminRequest.of("clients")))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageContaining("GET /clients was answered with a redirect (HTTP 302)");
        assertThat(RECEIVED).extracting(Received::path).doesNotContain("/moved");
    }

    @Test
    void theConfiguredReadTimeoutApplies() {
        long started = System.nanoTime();

        assertThatThrownBy(() -> api.get(AdminRequest.of("roles")))
                .isInstanceOf(KeycloakApiException.class)
                .hasMessageEndingWith("(HttpTimeoutException: no answer within spring.http.clients.read-timeout)");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2500));
    }
}
