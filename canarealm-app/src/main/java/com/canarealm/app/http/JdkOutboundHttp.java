// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.http;

import com.canarealm.core.http.HttpReply;
import com.canarealm.core.http.OutboundHttp;
import com.canarealm.core.http.OutboundHttpException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class JdkOutboundHttp implements OutboundHttp {

    private final HttpClient client;
    private final Duration readTimeout;

    public JdkOutboundHttp(Duration connectTimeout, Duration readTimeout) {
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(connectTimeout)
                .build();
        this.readTimeout = readTimeout;
    }

    @Override
    public HttpReply postJson(URI uri, String json) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(readTimeout)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            String body;
            try (InputStream in = response.body()) {
                body = new String(in.readNBytes(HttpReply.MAX_BODY), StandardCharsets.UTF_8);
            }
            return new HttpReply(response.statusCode(), body, response.headers().firstValue("Retry-After"));
        } catch (IOException | UnresolvedAddressException e) {
            throw new OutboundHttpException("the request to " + uri.getHost() + " failed (" + reason(e) + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OutboundHttpException("the request to " + uri.getHost() + " was interrupted");
        }
    }

    static String reason(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null && !chain.contains(cause); cause = cause.getCause()) {
            chain.add(cause);
        }
        for (Throwable cause : chain) {
            if (cause instanceof HttpConnectTimeoutException) {
                return "no connection within spring.http.clients.connect-timeout";
            }
            if (cause instanceof HttpTimeoutException) {
                return "no answer within spring.http.clients.read-timeout";
            }
            if (cause instanceof UnresolvedAddressException) {
                return "unknown host";
            }
            if (cause instanceof ConnectException) {
                return "connection refused";
            }
        }
        return chain.getLast().getClass().getSimpleName();
    }
}
