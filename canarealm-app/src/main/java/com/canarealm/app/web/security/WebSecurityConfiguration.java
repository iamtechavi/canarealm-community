// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

import com.canarealm.app.web.UiProperties;
import jakarta.servlet.DispatcherType;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WebSecurityConfiguration {

    public static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'self'; style-src 'self';"
            + " img-src 'self' data:; font-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none';"
            + " base-uri 'none'; object-src 'none'";
    public static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=()";
    public static final String ADMIN_ROLE = "ADMIN";

    private static final Logger log = LoggerFactory.getLogger(WebSecurityConfiguration.class);

    @Bean
    AdminAccount adminAccount(UiProperties ui) {
        AdminAccount account = AdminAccount.of(ui.admin(), new SecureRandom());
        switch (account.source()) {
            case GENERATED -> log.warn("""


                    Using generated administrator password: {}

                    Canarealm made this password for the user '{}' because canarealm.ui.admin.password is not set. \
                    It is shown only now, is not stored, and changes at every start. Set CANAREALM_UI_ADMIN_PASSWORD \
                    to a {} value to choose your own.
                    """, account.generatedPassword(), account.username(), AdminAccount.BCRYPT_PREFIX);
            case NOOP -> log.warn("canarealm.ui.admin.password is not encoded ({}); use a {} value outside a lab",
                    AdminAccount.NOOP_PREFIX, AdminAccount.BCRYPT_PREFIX);
            case BCRYPT -> log.info("The administrator '{}' signs in with the configured bcrypt password", account.username());
        }
        return new AdminAccount(account.username(), account.encodedPassword(), account.source(), null);
    }

    @Bean
    UserDetailsService administratorAccount(AdminAccount account) {
        return new InMemoryUserDetailsManager(User.withUsername(account.username()).password(account.encodedPassword())
                .roles(ADMIN_ROLE).build());
    }

    @Bean
    LoginAttempts loginAttempts(UiProperties ui, Clock clock) {
        return new LoginAttempts(ui.login().maxFailures(), ui.login().lockout(), ui.login().maxLockout(), clock);
    }

    @Bean
    SecurityFilterChain uiSecurityFilterChain(HttpSecurity http, UserDetailsService administrator, AdminAccount account,
            LoginAttempts attempts, UiProperties ui, Clock clock, ObjectProvider<SignInMethod> signInMethods,
            Environment environment)
            throws Exception {
        if (ui.session().maxLifetime() == null || ui.session().maxLifetime().isNegative()
                || ui.session().maxLifetime().isZero()) {
            throw new InvalidUiConfigurationException("canarealm.ui.session.max-lifetime must be positive");
        }
        DaoAuthenticationProvider passwords = new DaoAuthenticationProvider(administrator);
        passwords.setPasswordEncoder(new AdminPasswordEncoder(account));
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setRequestMatcher(new AndRequestMatcher(pathPattern(HttpMethod.GET, "/**"),
                new NegatedRequestMatcher(SignInEntryPoint.HTMX),
                new NegatedRequestMatcher(new OrRequestMatcher(pathPattern("/assets/**"), pathPattern("/actuator/**"),
                        pathPattern("/favicon.ico"), pathPattern("/error"), pathPattern("/dashboard/cards")))));
        String cookie = environment.getProperty("server.servlet.session.cookie.name", "JSESSIONID");
        List<SignInMethod> methods = signInMethods.orderedStream().toList();
        List<AuthenticationProvider> providers = new ArrayList<>();
        providers.add(new LockingAuthenticationProvider(passwords, attempts));
        methods.forEach(method -> providers.add(method.authenticationProvider()));
        http.authenticationManager(new ProviderManager(providers))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers("/login", "/login/refused", "/error", "/assets/**", "/favicon.ico").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().hasRole(ADMIN_ROLE))
                .formLogin(form -> form.loginPage("/login").failureHandler(new SignInFailureHandler()).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout").deleteCookies(cookie))
                .requestCache(cache -> cache.requestCache(requestCache))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new SignInEntryPoint())
                        .accessDeniedHandler(new ExpiredFormHandler()))
                .addFilterBefore(new SessionLifetimeFilter(ui.session().maxLifetime(), clock),
                        SecurityContextHolderFilter.class)
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .frameOptions(frames -> frames.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY))
                        .crossOriginOpenerPolicy(opener -> opener.policy(
                                CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy.SAME_ORIGIN)));
        for (SignInMethod method : methods) {
            method.configure(http);
        }
        return http.build();
    }
}
