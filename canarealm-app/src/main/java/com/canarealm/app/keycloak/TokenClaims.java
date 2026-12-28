// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.keycloak;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class TokenClaims {

    static final int MAX_CLAIMS_LENGTH = 16 * 1024;
    static final long LAST_ISSUED_AT = Instant.parse("2200-01-01T00:00:00Z").getEpochSecond();

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private TokenClaims() {
    }

    public static Optional<Instant> issuedAt(String jwt) {
        if (jwt == null) {
            return Optional.empty();
        }
        int first = jwt.indexOf('.');
        int second = first < 0 ? -1 : jwt.indexOf('.', first + 1);
        if (first < 0 || second < 0 || second - first - 1 > MAX_CLAIMS_LENGTH || jwt.indexOf('.', second + 1) >= 0) {
            return Optional.empty();
        }
        try {
            JsonNode claims = MAPPER.readTree(Base64.getUrlDecoder().decode(jwt.substring(first + 1, second)));
            JsonNode iat = claims == null ? null : claims.get("iat");
            if (iat == null || !iat.isIntegralNumber() || !iat.canConvertToLong() || iat.longValue() <= 0
                    || iat.longValue() >= LAST_ISSUED_AT) {
                return Optional.empty();
            }
            return Optional.of(Instant.ofEpochSecond(iat.longValue()));
        } catch (IllegalArgumentException | JacksonException | DateTimeException e) {
            return Optional.empty();
        }
    }
}
