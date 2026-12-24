// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.canarealm.app.web.UiProperties;
import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

class AdminAccountTest {

    private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    @Test
    void aBcryptValueFromHtpasswdIsAccepted() {
        String hash = new BCryptPasswordEncoder(BCryptPasswordEncoder.BCryptVersion.$2Y, 12).encode("s3cret-Passw0rd");

        AdminAccount account = AdminAccount.of(new UiProperties.Admin("admin", "{bcrypt}" + hash), new SecureRandom());

        assertThat(hash).startsWith("$2y$12$");
        assertThat(account.source()).isEqualTo(AdminAccount.PasswordSource.BCRYPT);
        assertThat(ENCODER.matches("s3cret-Passw0rd", account.encodedPassword())).isTrue();
        assertThat(account.toString()).doesNotContain(hash);
    }

    @Test
    void aNoopValueIsAcceptedForTheLab() {
        AdminAccount account = AdminAccount.of(new UiProperties.Admin("admin", "{noop}lab-password-1"), new SecureRandom());

        assertThat(account.source()).isEqualTo(AdminAccount.PasswordSource.NOOP);
        assertThat(ENCODER.matches("lab-password-1", account.encodedPassword())).isTrue();
    }

    @Test
    void withoutAPasswordARandomOneIsMadeAndOnlyItsBcryptHashIsKept() {
        AdminAccount first = AdminAccount.of(new UiProperties.Admin("admin", ""), new SecureRandom());
        AdminAccount second = AdminAccount.of(new UiProperties.Admin("admin", null), new SecureRandom());

        assertThat(first.source()).isEqualTo(AdminAccount.PasswordSource.GENERATED);
        assertThat(first.generatedPassword()).hasSize(24).matches("[A-HJ-NP-Za-km-z2-9]+");
        assertThat(first.encodedPassword()).startsWith("{bcrypt}$2a$10$").doesNotContain(first.generatedPassword());
        assertThat(ENCODER.matches(first.generatedPassword(), first.encodedPassword())).isTrue();
        assertThat(second.generatedPassword()).isNotEqualTo(first.generatedPassword());
        assertThat(first.toString()).doesNotContain(first.generatedPassword());
    }

    @Test
    void aPlainOrBrokenPasswordRefusesToStartWithoutShowingIt() {
        assertThatThrownBy(() -> AdminAccount.of(new UiProperties.Admin("admin", "plain-text-secret"), new SecureRandom()))
                .isInstanceOf(InvalidUiConfigurationException.class)
                .hasMessageContaining("must start with {bcrypt}").hasMessageNotContaining("plain-text-secret");
        assertThatThrownBy(() -> AdminAccount.of(new UiProperties.Admin("admin", "{bcrypt}not-a-hash"), new SecureRandom()))
                .hasMessageContaining("not a bcrypt hash").hasMessageNotContaining("not-a-hash");
        assertThatThrownBy(() -> AdminAccount.of(new UiProperties.Admin("admin", "{noop}short"), new SecureRandom()))
                .hasMessageContaining("fewer than 8").hasMessageNotContaining("short\"");
        assertThatThrownBy(() -> AdminAccount.of(new UiProperties.Admin("ad min", "{noop}lab-password"), new SecureRandom()))
                .hasMessageContaining("canarealm.ui.admin.username");
        assertThatThrownBy(() -> AdminAccount.of(new UiProperties.Admin("admin", "{pbkdf2}abc"), new SecureRandom()))
                .hasMessageContaining("must start with {bcrypt}");
    }
}
