// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

public record IssuedToken(String accessToken, long expiresIn) {

    @Override
    public String toString() {
        return "IssuedToken[accessToken=******, expiresIn=" + expiresIn + "]";
    }
}
