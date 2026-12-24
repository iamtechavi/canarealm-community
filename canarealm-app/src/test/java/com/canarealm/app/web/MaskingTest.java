// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.keycloak.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MaskingTest {

    @Test
    void secretsAddressesChatIdsAndUrlsAreMasked() {
        assertThat(Masking.secret("value")).isEqualTo("Set (hidden)");
        assertThat(Masking.secret("")).isEqualTo("Not set");
        assertThat(Masking.email("secops@lab.local")).isEqualTo("s\u2022\u2022\u2022@lab.local");
        assertThat(Masking.email("broken")).isEqualTo("\u2022\u2022\u2022");
        assertThat(Masking.chatId("-1001234567890")).isEqualTo("\u2022\u2022\u2022890");
        assertThat(Masking.chatId("@canarealm_alerts")).isEqualTo("@c\u2022\u2022\u2022");
        assertThat(Masking.host("https://hooks.slack.com/services/T0/B0/secretpart")).isEqualTo("hooks.slack.com (URL hidden)")
                .doesNotContain("secretpart");
    }

    @Test
    void theStorageIsDescribedWithoutCredentialsOrQuery() {
        assertThat(Masking.storage("jdbc:h2:file:/data/canarealm;MODE=PostgreSQL", "/data"))
                .isEqualTo(new Masking.Storage("H2 file", "/data"));
        assertThat(Masking.storage("jdbc:postgresql://user:pw@db.example.com:5432/canarealm?password=pw&ssl=true", null))
                .isEqualTo(new Masking.Storage("PostgreSQL", "db.example.com:5432/canarealm"));
        assertThat(Masking.storage("jdbc:postgresql://db:5432/canarealm", null).location()).isEqualTo("db:5432/canarealm");
        assertThat(Masking.storage("jdbc:mysql://x/y?password=pw", null).toString()).doesNotContain("pw");
    }

    @Test
    void timesAreShownInUtcWithARelativeHint() {
        MutableClock clock = new MutableClock();
        Formats formats = new Formats(clock);
        Instant then = clock.instant().minusSeconds(130);

        assertThat(formats.time(then)).isEqualTo("2026-12-20 09:57:50 UTC");
        assertThat(formats.iso(then)).isEqualTo("2026-12-20T09:57:50Z");
        assertThat(formats.clock(then)).isEqualTo("09:57:50 UTC");
        assertThat(formats.ago(then)).isEqualTo("2 minutes ago");
        assertThat(formats.ago(clock.instant())).isEqualTo("just now");
        assertThat(formats.ago(clock.instant().plusSeconds(240))).isEqualTo("in 4 minutes");
        assertThat(formats.every(Duration.ofMinutes(5))).isEqualTo("every 5 minutes");
        assertThat(formats.every(Duration.ofSeconds(15))).isEqualTo("every 15 seconds");
        assertThat(formats.exact(Duration.ofHours(12))).isEqualTo("12 hours");
        assertThat(formats.exact(Duration.ofDays(180))).isEqualTo("180 days");
        assertThat(formats.plural(1, "change")).isEqualTo("1 change");
        assertThat(formats.cut("a".repeat(200))).hasSize(Formats.LIST_TEXT).endsWith("\u2026");
        assertThat(formats.hash("2f32a6bb0a16ffff")).isEqualTo("2f32a6bb0a16");
        assertThat(formats.startOfToday()).isEqualTo(Instant.parse("2026-12-20T00:00:00Z"));
    }
}
