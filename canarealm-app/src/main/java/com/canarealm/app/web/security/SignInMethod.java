// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

public interface SignInMethod {

    String label();

    String startPath();

    AuthenticationProvider authenticationProvider();

    void configure(HttpSecurity http) throws Exception;

    default boolean available() {
        return true;
    }
}
