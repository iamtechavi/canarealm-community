// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.changes;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.web.changes.SnapshotDiff.Cell;
import com.canarealm.app.web.changes.SnapshotDiff.Hunk;
import com.canarealm.app.web.changes.SnapshotDiff.Kind;
import com.canarealm.app.web.changes.SnapshotDiff.Result;
import com.canarealm.core.snapshot.CanonicalJson;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SnapshotDiffTest {

    private static final String BEFORE = """
            {"clientScopes":{"roles":{"name":"roles","scopeMappings":{"client":{},"realm":[]}}},"format":1,
             "realm":{"a":1,"b":2,"c":3,"d":4,"e":5,"f":6,"g":7,"h":8},
             "roles":{"customer":{"name":"customer"}}}""";
    private static final String AFTER = """
            {"clientScopes":{"roles":{"name":"roles","scopeMappings":{"client":{},"realm":["SALES_MANAGER"]}}},"format":1,
             "realm":{"a":1,"b":2,"c":3,"d":4,"e":5,"f":6,"g":7,"h":8},
             "roles":{"SALES_MANAGER":{"name":"SALES_MANAGER"},"customer":{"name":"customer"}}}""";

    @Test
    void theCanonicalJsonIsPrettyPrintedWithOneArrayElementPerLineAndThePathOfEachLine() {
        List<SnapshotDiff.JsonLine> lines = SnapshotDiff.pretty(CanonicalJson.parse(AFTER));

        assertThat(lines.stream().map(SnapshotDiff.JsonLine::text).limit(10).toList()).containsExactly(
                "{",
                "  \"clientScopes\": {",
                "    \"roles\": {",
                "      \"name\": \"roles\",",
                "      \"scopeMappings\": {",
                "        \"client\": {},",
                "        \"realm\": [",
                "          \"SALES_MANAGER\"",
                "        ]",
                "      }");
        assertThat(lines.get(6).path()).isEqualTo("clientScopes › roles › scopeMappings › realm");
        assertThat(lines.get(7).path()).isEqualTo("clientScopes › roles › scopeMappings › realm");
        assertThat(lines.getFirst().path()).isEmpty();
    }

    @Test
    void theIncidentGivesTwoHunksWithTheirJsonLocationAndThreeLinesOfContext() {
        Result result = SnapshotDiff.of(BEFORE, AFTER).result();

        assertThat(result.hunks()).extracting(Hunk::heading)
                .containsExactly("clientScopes › roles › scopeMappings › realm", "roles › SALES_MANAGER");
        Hunk mapping = result.hunks().getFirst();
        assertThat(mapping.rows()).hasSize(3 + 3 + 3);
        assertThat(mapping.rows().get(3).left()).isEqualTo(new Cell(7, "        \"realm\": []", Kind.REMOVED));
        assertThat(mapping.rows().get(3).right()).isEqualTo(new Cell(7, "        \"realm\": [", Kind.ADDED));
        assertThat(mapping.rows().get(4).left().kind()).isEqualTo(Kind.EMPTY);
        assertThat(mapping.rows().get(4).right()).isEqualTo(new Cell(8, "          \"SALES_MANAGER\"", Kind.ADDED));
        assertThat(mapping.rows().get(6).left().kind()).isEqualTo(Kind.CONTEXT);
        assertThat(mapping.rows().get(6).right().number()).isEqualTo(10);
        assertThat(mapping.lines()).extracting(SnapshotDiff.Line::kind).containsExactly(Kind.CONTEXT, Kind.CONTEXT,
                Kind.CONTEXT, Kind.REMOVED, Kind.ADDED, Kind.ADDED, Kind.ADDED, Kind.CONTEXT, Kind.CONTEXT, Kind.CONTEXT);
        assertThat(result.hunks().get(1).rows()).anySatisfy(row -> assertThat(row.right().text())
                .isEqualTo("    \"SALES_MANAGER\": {"));
        assertThat(result.changedLines()).isEqualTo(4 + 3);
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void identicalSnapshotsHaveNoHunks() {
        assertThat(SnapshotDiff.of(BEFORE, BEFORE).result().empty()).isTrue();
        assertThat(SnapshotDiff.of(BEFORE, BEFORE).unified("a", "b")).isEmpty();
    }

    @Test
    void aLongDiffIsCutAtTheLimitAndSaysSo() {
        String many = "{\"roles\":{" + IntStream.range(0, 300).mapToObj(i -> "\"r" + i + "\":" + i)
                .collect(Collectors.joining(",")) + "}}";
        String changed = "{\"roles\":{" + IntStream.range(0, 300).mapToObj(i -> "\"r" + i + "\":" + (i + 1000))
                .collect(Collectors.joining(",")) + "}}";

        Result result = SnapshotDiff.of(many, changed).result();

        assertThat(result.changedLines()).isEqualTo(600);
        assertThat(result.shownChangedLines()).isEqualTo(SnapshotDiff.MAX_CHANGED_LINES);
        assertThat(result.truncated()).isTrue();
        long shown = result.hunks().stream().flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.kind() != Kind.CONTEXT).count();
        assertThat(shown).isEqualTo(SnapshotDiff.MAX_CHANGED_LINES);
    }

    @Test
    void theUnifiedTextIsAnOrdinaryDiffOfThePrettyPrintedSnapshots() {
        String text = SnapshotDiff.of(BEFORE, AFTER).unified("snapshot-1.json", "snapshot-2.json");

        assertThat(text).startsWith("--- snapshot-1.json\n+++ snapshot-2.json\n@@ -4,7 +4,9 @@")
                .contains("\n-        \"realm\": []\n+        \"realm\": [\n+          \"SALES_MANAGER\"\n+        ]\n")
                .contains("+    \"SALES_MANAGER\": {\n");
    }

    @Test
    void secretsStayMaskedBecauseOnlyTheStoredTextIsCompared() {
        String before = "{\"clients\":{\"shop-api\":{\"secret\":\"**********\",\"enabled\":true}}}";
        String after = "{\"clients\":{\"shop-api\":{\"secret\":\"**********\",\"enabled\":false}}}";

        Result result = SnapshotDiff.of(before, after).result();

        assertThat(result.hunks().getFirst().rows()).allSatisfy(row -> assertThat(row.left().text() + row.right().text())
                .doesNotContain("lab-secret"));
        assertThat(result.hunks().getFirst().heading()).isEqualTo("clients › shop-api › enabled");
    }
}
