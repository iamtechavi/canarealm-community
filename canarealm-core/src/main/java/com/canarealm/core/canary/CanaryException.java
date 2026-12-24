// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.canary;

public class CanaryException extends RuntimeException {

    private final CanaryError error;

    public CanaryException(CanaryError error, String message) {
        super(message);
        this.error = error;
    }

    public CanaryError error() {
        return error;
    }
}
