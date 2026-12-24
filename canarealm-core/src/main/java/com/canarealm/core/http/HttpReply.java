// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.http;

import java.util.Optional;

public record HttpReply(int status, String body, Optional<String> retryAfter) {

    public static final int MAX_BODY = 65_536;

    public HttpReply {
        body = body == null ? "" : body.length() > MAX_BODY ? body.substring(0, MAX_BODY) : body;
        retryAfter = retryAfter == null ? Optional.empty() : retryAfter;
    }

    public boolean successful() {
        return status >= 200 && status < 300;
    }
}
