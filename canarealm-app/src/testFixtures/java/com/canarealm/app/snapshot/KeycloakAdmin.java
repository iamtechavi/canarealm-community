// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.snapshot;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class KeycloakAdmin {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String serverUrl;
    private final String realm;
    private final String loginForm;

    public KeycloakAdmin(String serverUrl, String realm, String username, String password) {
        this.serverUrl = serverUrl;
        this.realm = realm;
        this.loginForm = "grant_type=password&client_id=admin-cli&username=" + encode(username)
                + "&password=" + encode(password);
    }

    public JsonNode get(String path) {
        return JSON.readTree(send(request(path).GET(), 200).body());
    }

    public JsonNode post(String path, String body, int expectedStatus) {
        String answer = send(request(path).header("Content-Type", "application/json").POST(BodyPublishers.ofString(body)),
                expectedStatus).body();
        return answer.isBlank() ? JSON.createObjectNode() : JSON.readTree(answer);
    }

    public void put(String path, String body) {
        send(request(path).header("Content-Type", "application/json").PUT(BodyPublishers.ofString(body)), 204);
    }

    public void delete(String path, String body) {
        send(request(path).header("Content-Type", "application/json").method("DELETE", BodyPublishers.ofString(body)), 204);
    }

    public void delete(String path) {
        send(request(path).DELETE(), 204);
    }

    public void createRealm(String body) {
        send(HttpRequest.newBuilder(URI.create(serverUrl + "/admin/realms"))
                .header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(60))
                .POST(BodyPublishers.ofString(body)), 201);
    }

    public String clientScopeId(String name) {
        for (JsonNode scope : get("/client-scopes")) {
            if (scope.path("name").asString().equals(name)) {
                return scope.path("id").asString();
            }
        }
        throw new AssertionError("client scope " + name + " not found");
    }

    public void breakTokens(String role, String scope) {
        post("/roles", "{\"name\":\"" + role + "\",\"description\":\"held by nobody\"}", 201);
        JsonNode created = get("/roles/" + role);
        post("/client-scopes/" + clientScopeId(scope) + "/scope-mappings/realm",
                "[{\"id\":\"" + created.path("id").asString() + "\",\"name\":\"" + role + "\"}]", 204);
    }

    public void fixTokens(String role, String scope) {
        JsonNode existing = get("/roles/" + role);
        delete("/client-scopes/" + clientScopeId(scope) + "/scope-mappings/realm",
                "[{\"id\":\"" + existing.path("id").asString() + "\",\"name\":\"" + role + "\"}]");
        delete("/roles/" + role);
    }

    private String token() {
        HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create(serverUrl + "/realms/master/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(loginForm)), 200);
        return JSON.readTree(response.body()).path("access_token").asString();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(serverUrl + "/admin/realms/" + realm + path))
                .header("Authorization", "Bearer " + token())
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(30));
    }

    private HttpResponse<String> send(HttpRequest.Builder request, int expectedStatus) {
        try {
            HttpResponse<String> response = http.send(request.build(), BodyHandlers.ofString());
            if (response.statusCode() != expectedStatus) {
                throw new AssertionError(response.request().method() + " " + response.request().uri() + " answered "
                        + response.statusCode() + " instead of " + expectedStatus);
            }
            return response;
        } catch (IOException e) {
            throw new AssertionError("Keycloak call failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
