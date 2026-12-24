// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

class LockingAuthenticationProviderTest {

    @Test
    void fiftyParallelWrongPasswordsGetOnlyFivePasswordChecks() throws Exception {
        AtomicInteger checked = new AtomicInteger();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger mostAtOnce = new AtomicInteger();
        AuthenticationProvider slow = new AuthenticationProvider() {
            @Override
            public Authentication authenticate(Authentication authentication) {
                checked.incrementAndGet();
                mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    running.decrementAndGet();
                }
                throw new BadCredentialsException("wrong password");
            }

            @Override
            public boolean supports(Class<?> authentication) {
                return true;
            }
        };
        LoginAttempts attempts = new LoginAttempts(5, Duration.ofMinutes(1), Duration.ofMinutes(15), Clock.systemUTC());
        LockingAuthenticationProvider provider = new LockingAuthenticationProvider(slow, attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 50; i++) {
                String password = "guess-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        provider.authenticate(token("admin", password, "10.0.0.1"));
                        return "signed in";
                    } catch (AuthenticationException e) {
                        return e.getClass().getSimpleName();
                    }
                }));
            }
            start.countDown();
        }
        List<String> outcomes = new ArrayList<>();
        for (Future<String> result : results) {
            outcomes.add(result.get());
        }

        assertThat(checked.get()).isEqualTo(5);
        assertThat(mostAtOnce.get()).isLessThanOrEqualTo(LockingAuthenticationProvider.CONCURRENT_CHECKS);
        assertThat(outcomes).doesNotContain("signed in");
        assertThat(outcomes.stream().filter("BadCredentialsException"::equals).count()).isEqualTo(4);
        assertThat(outcomes.stream().filter(outcome -> outcome.equals("SignInBusyException")
                || outcome.equals("SignInLockedException")).count()).isEqualTo(46);
        assertThat(attempts.lockedFor("admin", "10.0.0.1")).isPresent();
        assertThat(attempts.begin("admin", "10.0.0.1").verdict()).isEqualTo(LoginAttempts.Verdict.LOCKED);
    }

    @Test
    void aFullQueueOfPasswordChecksTurnsTheNextSignInAwayAndFreesItsPlace() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch entered = new CountDownLatch(1);
        AuthenticationProvider blocking = new AuthenticationProvider() {
            @Override
            public Authentication authenticate(Authentication authentication) {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return UsernamePasswordAuthenticationToken.authenticated(authentication.getName(), null, List.of());
            }

            @Override
            public boolean supports(Class<?> authentication) {
                return true;
            }
        };
        LoginAttempts attempts = new LoginAttempts(5, Duration.ofMinutes(1), Duration.ofMinutes(15), Clock.systemUTC());
        LockingAuthenticationProvider provider = new LockingAuthenticationProvider(blocking, attempts, 1,
                Duration.ofMillis(50));
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Authentication> first = pool.submit(() -> provider.authenticate(token("admin", "right", "10.0.0.2")));
            entered.await();
            String second;
            try {
                provider.authenticate(token("admin", "right", "10.0.0.3"));
                second = "signed in";
            } catch (SignInBusyException e) {
                second = "busy";
            }
            release.countDown();

            assertThat(second).isEqualTo("busy");
            assertThat(first.get().isAuthenticated()).isTrue();
        }
        assertThat(provider.authenticate(token("admin", "right", "10.0.0.3")).isAuthenticated()).isTrue();
    }

    private static UsernamePasswordAuthenticationToken token(String username, String password, String address) {
        UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.unauthenticated(username, password);
        token.setDetails(new WebAuthenticationDetails(address, null));
        return token;
    }
}
