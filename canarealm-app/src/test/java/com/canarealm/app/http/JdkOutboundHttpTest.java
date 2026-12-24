// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.canarealm.core.http.HttpReply;
import com.canarealm.core.http.OutboundHttpException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JdkOutboundHttpTest {

    private static final String SECRET_PATH = "/bot123456789:AAH-secret-token-part-abcdefghij/sendMessage";

    private final List<String> received = new ArrayList<>();
    private HttpServer server;
    private final JdkOutboundHttp http = new JdkOutboundHttp(Duration.ofSeconds(2), Duration.ofSeconds(1));

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().getFirst("Content-Type") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (exchange.getRequestURI().getPath().startsWith("/slow")) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"ok\":false}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Retry-After", "7");
            exchange.sendResponseHeaders(exchange.getRequestURI().getPath().startsWith("/redirect") ? 302 : 429, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    void postsJsonAndReturnsStatusBodyAndRetryAfterWithoutFollowingRedirects() {
        HttpReply reply = http.postJson(uri(SECRET_PATH), "{\"text\":\"é\"}");
        HttpReply redirect = http.postJson(uri("/redirect"), "{}");

        assertThat(reply.status()).isEqualTo(429);
        assertThat(reply.body()).isEqualTo("{\"ok\":false}");
        assertThat(reply.retryAfter()).contains("7");
        assertThat(redirect.status()).isEqualTo(302);
        assertThat(received).first().isEqualTo("POST " + SECRET_PATH + " application/json; charset=utf-8 {\"text\":\"é\"}");
    }

    @Test
    void failuresNameTheHostButNeverThePath() throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        OutboundHttpException refused = catchThrowableOfType(OutboundHttpException.class,
                () -> http.postJson(URI.create("http://127.0.0.1:" + closed + SECRET_PATH), "{}"));
        OutboundHttpException slow = catchThrowableOfType(OutboundHttpException.class,
                () -> http.postJson(uri("/slow" + SECRET_PATH), "{}"));

        assertThat(refused).hasMessage("the request to 127.0.0.1 failed (connection refused)");
        assertThat(slow).hasMessage("the request to 127.0.0.1 failed (no answer within spring.http.clients.read-timeout)");
        assertThat(refused.getMessage() + slow.getMessage()).doesNotContain("AAH-secret", "/bot");
    }
}
