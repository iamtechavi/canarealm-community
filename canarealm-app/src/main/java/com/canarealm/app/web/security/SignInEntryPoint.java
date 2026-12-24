// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestHeaderRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

public class SignInEntryPoint implements AuthenticationEntryPoint {

    public static final RequestMatcher HTMX = new RequestHeaderRequestMatcher("HX-Request", "true");
    public static final String EXPIRED = "/login?expired";

    private final LoginUrlAuthenticationEntryPoint login = new LoginUrlAuthenticationEntryPoint("/login");
    private final LoginUrlAuthenticationEntryPoint expired = new LoginUrlAuthenticationEntryPoint(EXPIRED);

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException, ServletException {
        if (HTMX.matches(request)) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setHeader("HX-Redirect", request.getContextPath() + EXPIRED);
            return;
        }
        if (request.getRequestedSessionId() != null && !request.isRequestedSessionIdValid()) {
            expired.commence(request, response, exception);
            return;
        }
        login.commence(request, response, exception);
    }
}
