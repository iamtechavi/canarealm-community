// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.snapshot;

import static com.canarealm.core.snapshot.Json.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class CanonicalJsonTest {

    @Test
    void sortsKeysAtEveryDepthAndWritesCompactJson() {
        String written = CanonicalJson.write(json("{'b': 1, 'a': {'z': [ {'y': 1, 'x': 2} ], 'm': null}}"));

        assertThat(written).isEqualTo("{\"a\":{\"m\":null,\"z\":[{\"x\":2,\"y\":1}]},\"b\":1}");
    }

    @Test
    void keepsTheOrderOfArrays() {
        assertThat(CanonicalJson.write(json("['b', 'a', 'c']"))).isEqualTo("[\"b\",\"a\",\"c\"]");
    }

    @Test
    void theSameContentWithAnotherKeyOrderHasTheSameHash() {
        CanonicalSnapshot first = CanonicalSnapshot.of(json("{'realm': 'shop', 'enabled': true, 'attributes': {'b': '2', 'a': '1'}}"));
        CanonicalSnapshot second = CanonicalSnapshot.of(json("{'attributes': {'a': '1', 'b': '2'}, 'enabled': true, 'realm': 'shop'}"));

        assertThat(second.hash()).isEqualTo(first.hash());
        assertThat(second.json()).isEqualTo(first.json());
    }

    @Test
    void aRealChangeChangesTheHash() {
        CanonicalSnapshot before = CanonicalSnapshot.of(json("{'scopeMappings': {'realm': []}}"));
        CanonicalSnapshot after = CanonicalSnapshot.of(json("{'scopeMappings': {'realm': ['SALES_MANAGER']}}"));

        assertThat(after.hash()).isNotEqualTo(before.hash());
    }

    @Test
    void theHashIsTheSha256OfTheUtf8Json() {
        assertThat(CanonicalJson.sha256Hex("{}"))
                .isEqualTo("44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a");
        assertThat(CanonicalSnapshot.of(json("{}")).hash()).isEqualTo(CanonicalJson.sha256Hex("{}"));
        assertThat(CanonicalJson.sha256Hex("é")).hasSize(64).isNotEqualTo(CanonicalJson.sha256Hex("e"));
    }

    @Test
    void aSnapshotRejectsAWrongHashAndDoesNotPrintItsContent() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CanonicalSnapshot("{}", "ABC"));
        assertThat(CanonicalSnapshot.of(json("{'secret': 'x'}")).toString()).doesNotContain("secret");
    }
}
