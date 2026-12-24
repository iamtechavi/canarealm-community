// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.web.UiProperties;
import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AdminPasswordEncoderTest {

    @Test
    void theHashForUnknownUserNamesCostsAsMuchAsTheConfiguredPassword() {
        String hash = new BCryptPasswordEncoder(BCryptPasswordEncoder.BCryptVersion.$2Y, 12).encode("s3cret-Passw0rd");
        AdminAccount account = AdminAccount.of(new UiProperties.Admin("admin", "{bcrypt}" + hash), new SecureRandom());
        AdminPasswordEncoder encoder = new AdminPasswordEncoder(account);

        assertThat(account.bcryptCost()).isEqualTo(12);
        assertThat(encoder.encode("userNotFoundPassword")).startsWith("{bcrypt}$2a$12$");
        assertThat(encoder.matches("s3cret-Passw0rd", account.encodedPassword())).isTrue();
        assertThat(encoder.matches("wrong", account.encodedPassword())).isFalse();
    }

    @Test
    void aGeneratedPasswordAndALabPasswordGetAMatchingDummy() {
        AdminAccount generated = AdminAccount.of(new UiProperties.Admin("admin", ""), new SecureRandom());
        AdminAccount lab = AdminAccount.of(new UiProperties.Admin("admin", "{noop}lab-password-1"), new SecureRandom());

        assertThat(new AdminPasswordEncoder(generated).encode("x")).startsWith("{bcrypt}$2a$10$");
        assertThat(new AdminPasswordEncoder(lab).encode("x")).isEqualTo("{noop}x");
        assertThat(new AdminPasswordEncoder(lab).matches("lab-password-1", lab.encodedPassword())).isTrue();
    }
}
