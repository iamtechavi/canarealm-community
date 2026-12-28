// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class TokenClaimsTest {

    static String jwt(String claims) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8)) + ".c2lnbmF0dXJl";
    }

    @Test
    void readsTheIssueTimeOfAToken() {
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":1798113600,\"exp\":1798113900}")))
                .contains(Instant.ofEpochSecond(1798113600));
    }

    @Test
    void anythingElseGivesNoTime() {
        assertThat(TokenClaims.issuedAt(null)).isEmpty();
        assertThat(TokenClaims.issuedAt("opaque-token")).isEmpty();
        assertThat(TokenClaims.issuedAt("a.b")).isEmpty();
        assertThat(TokenClaims.issuedAt("a.%%%.c")).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"exp\":1798113900}"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":\"1798113600\"}"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":1798113600.5}"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":-5}"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":99999999999999}"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("not json"))).isEmpty();
        assertThat(TokenClaims.issuedAt(jwt("{\"iat\":1}") + ".extra")).isEmpty();
        assertThat(TokenClaims.issuedAt("a." + "A".repeat(TokenClaims.MAX_CLAIMS_LENGTH + 4) + ".c")).isEmpty();
    }
}
