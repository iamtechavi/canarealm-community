// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

public class SignInFailureHandler implements AuthenticationFailureHandler {

    public static final String LOCKED_MINUTES = SignInFailureHandler.class.getName() + ".lockedMinutes";

    private final RedirectStrategy redirect = new DefaultRedirectStrategy();

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        if (exception instanceof SignInLockedException locked) {
            long minutes = Math.max(1, (locked.remaining().toSeconds() + 59) / 60);
            request.getSession().setAttribute(LOCKED_MINUTES, minutes);
            redirect.sendRedirect(request, response, "/login?locked");
            return;
        }
        if (exception instanceof SignInBusyException) {
            redirect.sendRedirect(request, response, "/login?busy");
            return;
        }
        redirect.sendRedirect(request, response, "/login?error");
    }
}
