// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import com.canarealm.app.metrics.MetricsToken;
import com.canarealm.app.metrics.ScrapeRefresh;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

final class MetricsRequestFilter extends OncePerRequestFilter {

    static final String ROLE = "METRICS";

    static final Duration FRESH = Duration.ofSeconds(15);

    static final Duration QUIET = Duration.ofMinutes(10);

    static final String CHALLENGE = "Bearer realm=\"canarealm\"";

    private static final Logger log = LoggerFactory.getLogger(MetricsRequestFilter.class);

    private final MetricsToken token;
    private final Supplier<List<ScrapeRefresh>> refreshes;
    private final Clock clock;
    private final ReentrantLock refreshing = new ReentrantLock();
    private final AtomicInteger refused = new AtomicInteger();
    private volatile Instant refreshedAt = Instant.MIN;
    private volatile Instant refusalLogged = Instant.MIN;
    private volatile Instant failureLogged = Instant.MIN;

    MetricsRequestFilter(MetricsToken token, Supplier<List<ScrapeRefresh>> refreshes, Clock clock) {
        this.token = token;
        this.refreshes = refreshes;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (token == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        List<String> headers = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (headers.isEmpty()) {
            refuse(response, CHALLENGE);
            return;
        }
        String presented = headers.size() == 1 ? bearer(headers.getFirst()) : null;
        if (presented == null || !token.matches(presented)) {
            refuse(response, CHALLENGE + ", error=\"invalid_token\"");
            return;
        }
        refreshIfStale();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new PreAuthenticatedAuthenticationToken("prometheus", null,
                List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))));
        SecurityContextHolder.setContext(context);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    static String bearer(String header) {
        String value = header.strip();
        if (value.length() < 7 || !value.substring(0, 7).toLowerCase(Locale.ROOT).equals("bearer ")) {
            return null;
        }
        String presented = value.substring(7).strip();
        return presented.isEmpty() ? null : presented;
    }

    private void refuse(HttpServletResponse response, String challenge) {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
        int count = refused.incrementAndGet();
        Instant now = clock.instant();
        if (refusalLogged.plus(QUIET).isBefore(now)) {
            refusalLogged = now;
            refused.set(0);
            log.warn("Refused {} metrics request(s) without the right bearer token (canarealm.metrics.token)", count);
        }
    }

    private void refreshIfStale() {
        Instant now = clock.instant();
        if (refreshedAt.plus(FRESH).isAfter(now) || !refreshing.tryLock()) {
            return;
        }
        try {
            for (ScrapeRefresh refresh : refreshes.get()) {
                refresh.refresh();
            }
            refreshedAt = now;
        } catch (RuntimeException e) {
            if (failureLogged.plus(QUIET).isBefore(now)) {
                failureLogged = now;
                log.warn("The stored metrics could not be read; the scrape shows the values read before: {}",
                        e.getClass().getSimpleName());
            }
        } finally {
            refreshing.unlock();
        }
    }
}
