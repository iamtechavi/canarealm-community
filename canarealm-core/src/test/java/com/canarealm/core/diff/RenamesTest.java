// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.diff;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.core.lab.LabSamples;
import com.canarealm.core.snapshot.ResourceIndex;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class RenamesTest {

    private static ObjectNode renamedScope() {
        Renames rename = Renames.of(Map.of(List.of("clientScopes", "email"), List.of("clientScopes", "email-v2")));
        ObjectNode document = (ObjectNode) rename.rewrite(LabSamples.pristine());
        LabSamples.object(document, "/clientScopes/email-v2").put("name", "email-v2");
        return document;
    }

    private static ResourceIndex renamedIndex(Renames rename) {
        Map<String, List<String>> paths = new HashMap<>();
        LabSamples.index().paths().forEach((id, path) -> paths.put(id, rename.apply(path)));
        return new ResourceIndex(paths);
    }

    @Test
    void theSameIdUnderANewNameIsARenameAndReferencesFollowIt() {
        Renames expected = Renames.of(Map.of(List.of("clientScopes", "email"), List.of("clientScopes", "email-v2")));
        JsonNode previous = LabSamples.reparse(LabSamples.pristine());
        JsonNode current = LabSamples.reparse(renamedScope());

        Renames renames = Renames.detect(LabSamples.index(), renamedIndex(expected), previous, current);

        assertThat(renames.paths()).containsExactly(Map.entry(List.of("clientScopes", "email"),
                List.of("clientScopes", "email-v2")));
        JsonNode rewritten = renames.rewrite(previous);
        assertThat(CanonicalDiff.compare(rewritten, current).differences()).singleElement()
                .satisfies(difference -> assertThat(difference.pointer()).isEqualTo("/clientScopes/email-v2/name"));
        assertThat(rewritten.at("/clients/shop-web/defaultClientScopes").toString()).contains("\"email-v2\"")
                .doesNotContain("\"email\"");
        assertThat(previous.at("/clientScopes/email").isObject()).isTrue();
    }

    @Test
    void aMapperReCreatedUnderAnotherNameWithTheSameSettingsIsARename() {
        ObjectNode after = LabSamples.pristine();
        ObjectNode mappers = LabSamples.object(after, "/clientScopes/email/protocolMappers");
        ObjectNode mapper = (ObjectNode) mappers.remove("email verified");
        mapper.put("name", "email-verified");
        mappers.set("email-verified", mapper);

        Renames renames = Renames.detect(ResourceIndex.empty(), ResourceIndex.empty(),
                LabSamples.reparse(LabSamples.pristine()), LabSamples.reparse(after));

        assertThat(renames.paths()).containsExactly(Map.entry(
                List.of("clientScopes", "email", "protocolMappers", "email verified"),
                List.of("clientScopes", "email", "protocolMappers", "email-verified")));
    }

    @Test
    void aRenamedRoleAndClientAreReplacedInMappingsAndChildrenFollowTheirParent() {
        ObjectNode before = LabSamples.pristine();
        ((ArrayNode) before.at("/clientScopes/roles/scopeMappings/realm")).add("customer");
        LabSamples.object(before, "/clientScopes/roles/scopeMappings/client").putArray("shop-api").add("orders:read");
        Renames renames = Renames.of(Map.of(
                List.of("roles", "customer"), List.of("roles", "buyer"),
                List.of("clients", "shop-api"), List.of("clients", "orders-api"),
                List.of("clients", "shop-api", "protocolMappers", "x"), List.of("clients", "orders-api", "protocolMappers", "x")));

        JsonNode rewritten = renames.rewrite(before);

        assertThat(renames.paths()).hasSize(2);
        assertThat(rewritten.at("/clientScopes/roles/scopeMappings/realm").toString()).contains("\"buyer\"");
        assertThat(rewritten.at("/clientScopes/roles/scopeMappings/client/orders-api").isArray()).isTrue();
        assertThat(rewritten.at("/clients/orders-api").isObject()).isTrue();
        assertThat(renames.apply(List.of("clients", "shop-api", "protocolMappers", "m")))
                .containsExactly("clients", "orders-api", "protocolMappers", "m");
    }

    @Test
    void anObjectThatStillExistsUnderItsOldNameIsNoRename() {
        JsonNode pristine = LabSamples.reparse(LabSamples.pristine());

        assertThat(Renames.detect(LabSamples.index(), LabSamples.index(), pristine, pristine).isEmpty()).isTrue();
    }
}
