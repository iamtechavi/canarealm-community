// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LoginController {

    public static final String OIDC_ERROR = LoginController.class.getName() + ".oidcError";

    private final ObjectProvider<SignInMethod> signInMethods;
    private final ObjectProvider<AdminAccount> account;

    public LoginController(ObjectProvider<SignInMethod> signInMethods, ObjectProvider<AdminAccount> account) {
        this.signInMethods = signInMethods;
        this.account = account;
    }

    public record Message(String text, boolean error, String style) {
    }

    @GetMapping("/login")
    String login(HttpServletRequest request, Authentication authentication, Model model) {
        if (SignedInUser.of(authentication) != null) {
            return "redirect:/";
        }
        HttpSession session = request.getSession(false);
        Message message = null;
        if (request.getParameter("locked") != null) {
            Object minutes = session == null ? null : session.getAttribute(SignInFailureHandler.LOCKED_MINUTES);
            long wait = minutes instanceof Long value ? value : 1;
            message = new Message("Too many failed sign-ins. Wait " + wait + (wait == 1 ? " minute" : " minutes")
                    + ", then try again.", true, "error");
        } else if (request.getParameter("busy") != null) {
            message = new Message("Canarealm is checking too many sign-ins right now. Wait a moment, then try again.",
                    true, "info");
        } else if (request.getParameter("error") != null) {
            message = new Message("The username or password is wrong.", true, "error");
        } else if (request.getParameter("oidc-error") != null) {
            Object reason = session == null ? null : session.getAttribute(OIDC_ERROR);
            message = new Message("Sign-in through Keycloak did not work" + (reason == null ? "" : ": " + reason)
                    + ". Try again, or use the administrator password.", true, "error");
        } else if (request.getParameter("logout") != null) {
            message = new Message("You are signed out.", false, "ok");
        } else if (request.getParameter("expired") != null) {
            message = new Message("Your session ended. Sign in again.", false, "warning");
        } else if (request.getParameter("method-off") != null) {
            message = new Message("Sign-in through Keycloak is off at the moment. Use the administrator password.", true,
                    "warning");
        }
        List<SignInMethod> methods = signInMethods.orderedStream().filter(SignInMethod::available).toList();
        AdminAccount admin = account.getIfAvailable();
        model.addAttribute("message", message);
        model.addAttribute("signInMethods", methods);
        model.addAttribute("generatedPassword", admin != null && admin.source() == AdminAccount.PasswordSource.GENERATED);
        model.addAttribute("title", "Sign in");
        return "login";
    }

    @GetMapping("/login/refused")
    String refused(HttpServletRequest request, HttpServletResponse response, Model model) {
        HttpSession session = request.getSession(false);
        Object refusal = session == null ? null : session.getAttribute(SignInRefusal.SESSION_ATTRIBUTE);
        if (!(refusal instanceof SignInRefusal found)) {
            return "redirect:/login";
        }
        session.removeAttribute(SignInRefusal.SESSION_ATTRIBUTE);
        response.setStatus(HttpStatus.FORBIDDEN.value());
        model.addAttribute("refusal", found);
        model.addAttribute("title", "No access");
        return "refused";
    }
}
