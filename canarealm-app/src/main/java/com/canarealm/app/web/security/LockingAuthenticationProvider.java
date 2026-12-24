// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web.security;

import com.canarealm.core.describe.Names;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

public class LockingAuthenticationProvider implements AuthenticationProvider {

    static final int CONCURRENT_CHECKS = 4;
    static final Duration CHECK_WAIT = Duration.ofSeconds(10);

    private static final Logger log = LoggerFactory.getLogger(LockingAuthenticationProvider.class);

    private final AuthenticationProvider delegate;
    private final LoginAttempts attempts;
    private final Semaphore checks;
    private final Duration checkWait;

    public LockingAuthenticationProvider(AuthenticationProvider delegate, LoginAttempts attempts) {
        this(delegate, attempts, CONCURRENT_CHECKS, CHECK_WAIT);
    }

    LockingAuthenticationProvider(AuthenticationProvider delegate, LoginAttempts attempts, int concurrentChecks,
            Duration checkWait) {
        this.delegate = delegate;
        this.attempts = attempts;
        this.checks = new Semaphore(concurrentChecks, true);
        this.checkWait = checkWait;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String username = authentication.getName();
        String address = authentication.getDetails() instanceof WebAuthenticationDetails details
                ? details.getRemoteAddress() : null;
        String shown = address == null ? "an unknown address" : Names.plain(address);
        LoginAttempts.Admission admission = attempts.begin(username, address);
        if (admission.verdict() == LoginAttempts.Verdict.LOCKED) {
            throw new SignInLockedException(admission.delay());
        }
        if (admission.verdict() == LoginAttempts.Verdict.BUSY) {
            throw new SignInBusyException();
        }
        if (admission.throttleStarted()) {
            log.warn("Many wrong passwords for one user name from several addresses: password checks for it now run at"
                    + " most once every {}", attempts.nameInterval());
        }
        boolean finished = false;
        boolean acquired = false;
        try {
            if (!admission.delay().isZero()) {
                Thread.sleep(admission.delay());
            }
            acquired = checks.tryAcquire(checkWait.toMillis(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw new SignInBusyException();
            }
            Authentication result = delegate.authenticate(authentication);
            attempts.succeeded(username, address);
            finished = true;
            log.info("Administrator signed in with the password from {}", shown);
            return result;
        } catch (BadCredentialsException e) {
            Optional<Duration> lockout = attempts.failed(username, address);
            finished = true;
            if (lockout.isPresent()) {
                log.warn("Password sign-in from {} is locked for {} after too many failed attempts", shown, lockout.get());
                throw new SignInLockedException(lockout.get());
            }
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SignInBusyException();
        } finally {
            if (!finished) {
                attempts.abandoned(username, address);
            }
            if (acquired) {
                checks.release();
            }
        }
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
