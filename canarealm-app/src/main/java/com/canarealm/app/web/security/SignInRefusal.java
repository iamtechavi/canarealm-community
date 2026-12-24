// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import java.io.Serializable;

public record SignInRefusal(String username, String role, String reason, boolean claimMissing) implements Serializable {

    public static final String SESSION_ATTRIBUTE = SignInRefusal.class.getName();
}
