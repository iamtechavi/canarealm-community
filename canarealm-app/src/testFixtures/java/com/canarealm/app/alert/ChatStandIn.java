// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.alert;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ChatStandIn implements AutoCloseable {

    public record Request(String path, String query, JsonNode body) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private ChatStandIn(String answer) {
        this(200, answer);
    }

    private ChatStandIn(int status, String answer) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Request(exchange.getRequestURI().getPath(), exchange.getRequestURI().getRawQuery(),
                    JSON.readTree(body)));
            byte[] reply = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, reply.length == 0 ? -1 : reply.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(reply);
            }
        });
        server.start();
    }

    public static ChatStandIn telegram() {
        return new ChatStandIn("{\"ok\":true,\"result\":{\"message_id\":1}}");
    }

    public static ChatStandIn slack() {
        return new ChatStandIn("ok");
    }

    public static ChatStandIn answering(int status, String answer) {
        return new ChatStandIn(status, answer);
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    public List<String> texts() {
        return requests.stream().map(request -> request.body().has("blocks") ? request.body().path("blocks").toString()
                + request.body().path("text").asString() : request.body().path("text").asString()).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
