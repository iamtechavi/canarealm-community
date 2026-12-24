// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import com.canarealm.app.web.UiProperties;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public record AdminAccount(String username, String encodedPassword, PasswordSource source, String generatedPassword) {

    public enum PasswordSource {
        BCRYPT,
        NOOP,
        GENERATED
    }

    public static final String BCRYPT_PREFIX = "{bcrypt}";
    public static final String NOOP_PREFIX = "{noop}";

    private static final Pattern BCRYPT_HASH = Pattern.compile("\\$2[aby]?\\$(\\d\\d)\\$[./A-Za-z0-9]{53}");
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int GENERATED_LENGTH = 24;
    private static final int GENERATED_COST = 10;

    public static AdminAccount of(UiProperties.Admin admin, SecureRandom random) {
        String username = admin.username();
        if (!USERNAME.matcher(username).matches()) {
            throw new InvalidUiConfigurationException("canarealm.ui.admin.username must be 1 to 64 letters, digits or"
                    + " . _ @ -");
        }
        String password = admin.password();
        if (password.isEmpty()) {
            StringBuilder generated = new StringBuilder();
            for (int i = 0; i < GENERATED_LENGTH; i++) {
                generated.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            String encoded = BCRYPT_PREFIX + new BCryptPasswordEncoder(GENERATED_COST, random).encode(generated);
            return new AdminAccount(username, encoded, PasswordSource.GENERATED, generated.toString());
        }
        if (password.startsWith(BCRYPT_PREFIX)) {
            if (!BCRYPT_HASH.matcher(password.substring(BCRYPT_PREFIX.length())).matches()) {
                throw new InvalidUiConfigurationException("canarealm.ui.admin.password starts with {bcrypt}, but what"
                        + " follows is not a bcrypt hash (it must look like $2y$12$ and 53 more characters)");
            }
            return new AdminAccount(username, password, PasswordSource.BCRYPT, null);
        }
        if (password.startsWith(NOOP_PREFIX)) {
            if (password.length() - NOOP_PREFIX.length() < 8) {
                throw new InvalidUiConfigurationException("canarealm.ui.admin.password is {noop} with fewer than 8"
                        + " characters");
            }
            return new AdminAccount(username, password, PasswordSource.NOOP, null);
        }
        throw new InvalidUiConfigurationException("canarealm.ui.admin.password must start with {bcrypt} (recommended) or"
                + " {noop}; the value itself is not shown");
    }

    public int bcryptCost() {
        if (source == PasswordSource.NOOP) {
            return 0;
        }
        Matcher hash = BCRYPT_HASH.matcher(encodedPassword.substring(BCRYPT_PREFIX.length()));
        return hash.matches() ? Math.clamp(Integer.parseInt(hash.group(1)), 4, 31) : GENERATED_COST;
    }

    @Override
    public String toString() {
        return "AdminAccount[username=" + username + ", source=" + source + "]";
    }
}
