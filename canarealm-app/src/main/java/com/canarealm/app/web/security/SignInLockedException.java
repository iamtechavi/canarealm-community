// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import java.time.Duration;
import org.springframework.security.authentication.LockedException;

public class SignInLockedException extends LockedException {

    private final transient Duration remaining;

    public SignInLockedException(Duration remaining) {
        super("too many failed sign-ins");
        this.remaining = remaining;
    }

    public Duration remaining() {
        return remaining;
    }
}
