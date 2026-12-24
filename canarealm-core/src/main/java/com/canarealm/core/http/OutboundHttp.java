// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.core.http;

import java.net.URI;

public interface OutboundHttp {

    HttpReply postJson(URI uri, String json);
}
