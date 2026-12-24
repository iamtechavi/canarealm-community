// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import org.springframework.security.authentication.AuthenticationServiceException;

public class SignInBusyException extends AuthenticationServiceException {

    public SignInBusyException() {
        super("too many sign-ins are being checked");
    }
}
