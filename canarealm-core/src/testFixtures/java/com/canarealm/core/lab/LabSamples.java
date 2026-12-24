// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.lab;

import com.canarealm.core.events.AdminEvent;
import com.canarealm.core.snapshot.CanonicalJson;
import com.canarealm.core.snapshot.CanonicalPath;
import com.canarealm.core.snapshot.CanonicalSnapshot;
import com.canarealm.core.snapshot.ResourceIndex;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public final class LabSamples {

    public static final String PRISTINE_HASH = "2f32a6bb0a16";
    public static final String INCIDENT_HASH = "5edb3c506fa5";
    public static final String ROLES_SCOPE_ID = "bf774f28-a6ce-40bb-b47b-411e1269c083";
    public static final String REALM_ID = "96428039-acbb-4365-9498-12594e8968ec";
    public static final String MASTER_REALM_ID = "2d06b07e-4a2c-4f92-88f6-f6fb2b4ba3d4";
    public static final String MASTER_ADMIN_CLI_ID = "85f88d82-ca93-488f-b1d4-bb44e4e8b047";
    public static final String INCIDENT_ROLE_DESCRIPTION =
            "Canarealm lab: role held by nobody, used by break-tokens.sh to reproduce the incident.";

    private static final String PRISTINE = read("pristine.json");

    private LabSamples() {
    }

    public static ObjectNode pristine() {
        return (ObjectNode) CanonicalJson.parse(PRISTINE);
    }

    public static ObjectNode incident() {
        ObjectNode document = pristine();
        ((ArrayNode) document.at("/clientScopes/roles/scopeMappings/realm")).add("SALES_MANAGER");
        ObjectNode role = ((ObjectNode) document.path("roles")).putObject("SALES_MANAGER");
        role.putObject("attributes");
        role.put("clientRole", false);
        role.put("composite", false);
        role.put("description", INCIDENT_ROLE_DESCRIPTION);
        role.put("name", "SALES_MANAGER");
        return document;
    }

    public static ObjectNode clientDefaultScopeRemoved() {
        ObjectNode document = pristine();
        removeElement(document, "/clients/shop-web/defaultClientScopes", "roles");
        return document;
    }

    public static ObjectNode realmDefaultScopeRemoved() {
        ObjectNode document = pristine();
        removeElement(document, "/realmDefaultClientScopes/default", "roles");
        return document;
    }

    public static ObjectNode clientScopeMovedToOptional() {
        ObjectNode document = clientDefaultScopeRemoved();
        addElementSorted(document, "/clients/shop-web/optionalClientScopes", "roles");
        return document;
    }

    public static ObjectNode rolesMapperDeleted() {
        ObjectNode document = pristine();
        object(document, "/clientScopes/roles/protocolMappers").remove("realm roles");
        return document;
    }

    public static ObjectNode rolesMapperChanged() {
        ObjectNode document = pristine();
        ObjectNode config = object(document, "/clientScopes/roles/protocolMappers/realm roles/config");
        config.put("access.token.claim", "false");
        config.put("claim.name", "roles");
        return document;
    }

    public static ObjectNode clientMapperSavedUnchanged() {
        ObjectNode document = pristine();
        ObjectNode config = object(document, "/clients/account-console/protocolMappers/audience resolve/config");
        config.put("access.token.claim", "true");
        config.put("introspection.token.claim", "true");
        return document;
    }

    public static ObjectNode wildcardRedirects() {
        ObjectNode document = pristine();
        addElementSorted(document, "/clients/shop-web/redirectUris", "*");
        addElementSorted(document, "/clients/shop-web/redirectUris", "https://shop.example.com/*");
        return document;
    }

    public static ObjectNode clientCreated() {
        ObjectNode document = pristine();
        object(document, "/clients").set("partner-portal", partnerPortal());
        return document;
    }

    public static ObjectNode clientRoleMapped() {
        ObjectNode document = pristine();
        object(document, "/clientScopes/roles/scopeMappings/client").putArray("shop-api").add("orders:read");
        return document;
    }

    public static ObjectNode bruteForceOn() {
        ObjectNode document = pristine();
        object(document, "/realm").put("bruteForceProtected", true);
        return document;
    }

    public static ObjectNode identityProvidersHidden() {
        ObjectNode document = pristine();
        document.remove("identityProviders");
        addElementSorted(document, "/notVisible", "identityProviders");
        return document;
    }

    public static JsonNode reparse(JsonNode document) {
        return CanonicalJson.parse(CanonicalJson.write(document));
    }

    public static String shortHash(JsonNode document) {
        return CanonicalSnapshot.of(document).hash().substring(0, 12);
    }

    public static ObjectNode object(JsonNode document, String pointer) {
        return (ObjectNode) CanonicalPath.at(document, CanonicalPath.segments(pointer));
    }

    public static ArrayNode array(JsonNode document, String pointer) {
        return (ArrayNode) CanonicalPath.at(document, CanonicalPath.segments(pointer));
    }

    public static void removeElement(JsonNode document, String pointer, String value) {
        ArrayNode values = array(document, pointer);
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).asString().equals(value)) {
                values.remove(i);
                return;
            }
        }
        throw new IllegalArgumentException(value + " is not in " + pointer);
    }

    public static void addElementSorted(JsonNode document, String pointer, String value) {
        ArrayNode values = array(document, pointer);
        List<String> sorted = new ArrayList<>();
        values.forEach(element -> sorted.add(element.asString()));
        sorted.add(value);
        sorted.sort(null);
        values.removeAll();
        sorted.forEach(values::add);
    }

    public static ObjectNode partnerPortal() {
        return (ObjectNode) CanonicalJson.parse(read("partner-portal-client.json"));
    }

    public static ResourceIndex index() {
        Map<String, List<String>> paths = new HashMap<>();
        CanonicalJson.parse(read("resource-ids.json")).properties()
                .forEach(entry -> paths.put(entry.getKey(), CanonicalPath.segments(entry.getValue().asString())));
        return new ResourceIndex(paths);
    }

    public static List<AdminEvent> events(String step) {
        List<AdminEvent> events = new ArrayList<>();
        for (JsonNode raw : steps().path(step).path("events")) {
            AdminEvent.of(raw).ifPresent(events::add);
        }
        return events;
    }

    public static JsonNode rawEvents(String step) {
        return steps().path(step).path("events");
    }

    public static Instant windowStart(String step) {
        return Instant.ofEpochMilli(steps().path(step).path("window").get(0).asLong());
    }

    public static Instant windowEnd(String step) {
        return Instant.ofEpochMilli(steps().path(step).path("window").get(1).asLong());
    }

    private static JsonNode steps() {
        return CanonicalJson.parse(read("admin-events.json"));
    }

    private static String read(String name) {
        try (InputStream in = LabSamples.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalArgumentException("missing test resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
