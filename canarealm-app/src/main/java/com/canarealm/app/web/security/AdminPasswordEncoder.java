// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

final class AdminPasswordEncoder implements PasswordEncoder {

    private final PasswordEncoder matcher = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final BCryptPasswordEncoder bcrypt;

    AdminPasswordEncoder(AdminAccount account) {
        this.bcrypt = account.source() == AdminAccount.PasswordSource.NOOP ? null
                : new BCryptPasswordEncoder(account.bcryptCost());
    }

    @Override
    public String encode(CharSequence rawPassword) {
        return bcrypt == null ? AdminAccount.NOOP_PREFIX + rawPassword
                : AdminAccount.BCRYPT_PREFIX + bcrypt.encode(rawPassword);
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        return matcher.matches(rawPassword, encodedPassword);
    }
}
