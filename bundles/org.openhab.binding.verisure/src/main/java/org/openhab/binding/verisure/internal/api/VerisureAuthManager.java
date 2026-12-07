/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.verisure.internal.api;

import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.AuthLoginResult;
import org.openhab.binding.verisure.internal.api.exception.VerisureApiException;
import org.openhab.binding.verisure.internal.api.exception.VerisureAuthException;
import org.openhab.binding.verisure.internal.api.exception.VerisureMfaRequiredException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages the Verisure authentication and MFA state machine for a single bridge.
 * <p>
 * Supports token refresh via {@code GET /auth/token}, automatic trusted-device login via persisted
 * {@code vs-trust*} cookies, and interactive MFA step-up ({@code POST /auth/mfa} -> {@code POST /auth/mfa/validate}
 * -> {@code POST /auth/trust}). Uses a lightweight {@code stateLock} for in-memory state transitions so
 * {@link #setCredentials} and {@link #resetAuth} never block behind slow HTTP calls, while
 * {@code authInFlightLock} serializes single-flight network authentication.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureAuthManager {

    public enum AuthState {
        UNAUTHENTICATED,
        MFA_PENDING,
        MFA_AWAITING_CODE,
        AUTHENTICATED,
        AUTH_FAILED
    }

    private static final long[] RATE_LIMIT_BACKOFF_SECONDS = { 300L, 900L, 1800L };

    private final Logger logger = LoggerFactory.getLogger(VerisureAuthManager.class);
    private final VerisureApiClient apiClient;
    private final VerisureCookieStore cookieStore;
    private final Object stateLock = new Object();
    private final ReentrantLock authInFlightLock = new ReentrantLock();

    private volatile AuthState authState = AuthState.UNAUTHENTICATED;
    private volatile String statusMessage = "Not authenticated";
    private volatile long rateLimitUntilEpochMs = 0L;

    private int consecutiveRateLimits = 0;
    private long authGeneration = 0L;
    private volatile long resetCounter = 0L;
    private String username = "";
    private String password = "";
    private @Nullable String stepUpToken;

    public VerisureAuthManager(VerisureApiClient apiClient, VerisureCookieStore cookieStore) {
        this.apiClient = apiClient;
        this.cookieStore = cookieStore;
    }

    public void setCredentials(String username, String password) {
        synchronized (stateLock) {
            boolean changed = !this.username.equals(username) || !this.password.equals(password);
            this.username = username;
            this.password = password;
            cookieStore.switchUsername(username);
            if (changed) {
                authGeneration++;
                this.stepUpToken = null;
                logger.debug("Credentials updated (gen={}, previousState={}, hasTrustCookie={})", authGeneration,
                        authState, cookieStore.hasTrustCookie());
                if (authState == AuthState.AUTH_FAILED) {
                    setAuthStateLocked(AuthState.UNAUTHENTICATED, "Credentials updated");
                }
            }
        }
    }

    public AuthState getAuthState() {
        return authState;
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    public boolean hasTrustCookie() {
        return cookieStore.hasTrustCookie();
    }

    public long getRateLimitRemainingSeconds() {
        long remainingMs = rateLimitUntilEpochMs - System.currentTimeMillis();
        return remainingMs > 0 ? (remainingMs + 999L) / 1000L : 0L;
    }

    /**
     * Ensures the bridge has a valid {@code vs-access} token. Performs single-flight refresh or login
     * if needed, while guarding against repeated MFA triggers.
     */
    public void ensureAuthenticated() throws VerisureApiException {
        authInFlightLock.lock();
        long initialResetCount = resetCounter;
        try {
            checkRateLimit();

            final long gen;
            final AuthState currentState;
            final String currentMessage;
            synchronized (stateLock) {
                gen = authGeneration;
                currentState = authState;
                currentMessage = statusMessage;
            }

            if (currentState == AuthState.AUTHENTICATED && cookieStore.hasAccessToken()) {
                return;
            }

            logger.debug("ensureAuthenticated (state={}, gen={}, hasAccess={}, hasRefresh={}, hasTrust={})",
                    currentState, gen, cookieStore.hasAccessToken(), cookieStore.hasRefreshCredentials(),
                    cookieStore.hasTrustCookie());

            // 1. Try silent token refresh if we have vid + vs-refresh
            if (cookieStore.hasRefreshCredentials()) {
                try {
                    logger.debug("Attempting silent token refresh via GET /auth/token");
                    if (apiClient.getAuthToken()) {
                        synchronized (stateLock) {
                            if (authGeneration == gen) {
                                consecutiveRateLimits = 0;
                                setAuthStateLocked(AuthState.AUTHENTICATED, "Authenticated");
                                stepUpToken = null;
                            }
                        }
                        return;
                    }
                    logger.debug("Silent token refresh did not yield an access token; falling back to login");
                } catch (VerisureRateLimitException e) {
                    recordRateLimit(e);
                    throw e;
                } catch (VerisureApiException e) {
                    logger.debug("Token refresh failed, falling back to login: {}", e.getMessage());
                }
            }

            // 2. One-shot guard: do not re-trigger /auth/login while waiting for MFA user action
            if (currentState == AuthState.MFA_PENDING || currentState == AuthState.MFA_AWAITING_CODE) {
                logger.debug("Skipping login because MFA is already in progress (state={})", currentState);
                throw new VerisureMfaRequiredException(currentMessage, currentState == AuthState.MFA_AWAITING_CODE);
            }

            // 3. Perform full login (uses persisted vs-trust* cookies automatically if present)
            logger.debug("Performing full login (hasTrustCookie={})", cookieStore.hasTrustCookie());
            performLogin(gen);
        } finally {
            if (resetCounter != initialResetCount) {
                cookieStore.clearAll();
            }
            authInFlightLock.unlock();
        }
    }

    /**
     * Called when a GraphQL request receives an authentication error (HTTP 401 or {@code AUT_00001}).
     * Clears the stale access token and attempts a refresh or re-login.
     */
    public void handleUnauthorized() throws VerisureApiException {
        logger.debug("Handling unauthorized API response; clearing transient cookies and re-authenticating");
        synchronized (stateLock) {
            cookieStore.clearTransientCookies();
            if (authState == AuthState.AUTHENTICATED) {
                setAuthStateLocked(AuthState.UNAUTHENTICATED, "Session expired; re-authenticating");
            }
        }
        ensureAuthenticated();
    }

    /**
     * Requests a verification code via SMS/phone, email, or auto (phone with fallback to email).
     */
    public void requestMfa(String method) throws VerisureApiException {
        authInFlightLock.lock();
        long initialResetCount = resetCounter;
        try {
            checkRateLimit();
            final long gen;
            String token;
            synchronized (stateLock) {
                gen = authGeneration;
                token = stepUpToken;
            }

            logger.debug("Requesting MFA code (method={}, hasExistingStepUpToken={})", method,
                    token != null && !token.isBlank());
            if (token == null || token.isBlank()) {
                logger.debug("No active step-up token; initiating login to obtain one");
                AuthLoginResult result = executeLoginCall(gen);
                if (result.authenticated()) {
                    synchronized (stateLock) {
                        if (authGeneration == gen) {
                            consecutiveRateLimits = 0;
                            setAuthStateLocked(AuthState.AUTHENTICATED, "Authenticated");
                            stepUpToken = null;
                        }
                    }
                    logger.debug("Login succeeded directly without MFA during requestMfa");
                    return;
                }
                token = result.stepUpToken();
                if (token == null || token.isBlank()) {
                    throw new VerisureAuthException("Unable to initiate MFA: no step-up token returned");
                }
                synchronized (stateLock) {
                    if (authGeneration == gen) {
                        stepUpToken = token;
                    }
                }
            }

            String[] methodsToTry = "auto".equalsIgnoreCase(method) ? new String[] { "phone", "email" }
                    : new String[] { "email".equalsIgnoreCase(method) ? "email" : "phone" };

            VerisureApiException lastError = null;
            for (String m : methodsToTry) {
                try {
                    logger.debug("Sending MFA verification code request via {}", m);
                    apiClient.postRequestMfa(m, token);
                    synchronized (stateLock) {
                        if (authGeneration == gen) {
                            consecutiveRateLimits = 0;
                            setAuthStateLocked(AuthState.MFA_AWAITING_CODE,
                                    "Verification code sent via " + m + ". Enter the code to complete login.");
                        }
                    }
                    return;
                } catch (VerisureRateLimitException e) {
                    recordRateLimit(e);
                    throw e;
                } catch (VerisureApiException e) {
                    lastError = e;
                    logger.debug("MFA request via {} failed: {}", m, e.getMessage());
                }
            }

            String errMsg = "Failed to request MFA code: "
                    + (lastError != null ? lastError.getMessage() : "unknown error");
            synchronized (stateLock) {
                if (authGeneration == gen) {
                    setAuthStateLocked(AuthState.MFA_PENDING, errMsg);
                }
            }
            if (lastError != null) {
                throw lastError;
            }
            throw new VerisureApiException(errMsg);
        } finally {
            if (resetCounter != initialResetCount) {
                cookieStore.clearAll();
            }
            authInFlightLock.unlock();
        }
    }

    /**
     * Validates a user-provided MFA code and marks the session as trusted.
     */
    public void validateMfa(String code) throws VerisureApiException {
        authInFlightLock.lock();
        long initialResetCount = resetCounter;
        try {
            checkRateLimit();
            String trimmedCode = code.trim();
            if (trimmedCode.isEmpty()) {
                throw new VerisureAuthException("MFA code must not be empty");
            }
            final long gen;
            final @Nullable String token;
            synchronized (stateLock) {
                gen = authGeneration;
                token = stepUpToken;
            }
            if (token == null || token.isBlank()) {
                throw new VerisureAuthException("No active MFA challenge. Request a verification code first.");
            }

            logger.debug("Validating user-submitted MFA code (gen={})", gen);
            try {
                apiClient.postValidateMfa(trimmedCode, token);
            } catch (VerisureRateLimitException e) {
                recordRateLimit(e);
                throw e;
            } catch (VerisureAuthException e) {
                logger.debug("MFA code validation rejected: {}", e.getMessage());
                synchronized (stateLock) {
                    if (authGeneration == gen) {
                        statusMessage = "MFA code rejected. Enter a valid code or request a new one.";
                    }
                }
                throw e;
            }

            try {
                apiClient.postTrustDevice();
            } catch (VerisureApiException e) {
                logger.warn("MFA succeeded, but marking device as trusted failed: {}", e.getMessage());
            }

            synchronized (stateLock) {
                if (authGeneration != gen) {
                    return;
                }
                stepUpToken = null;
                consecutiveRateLimits = 0;
            }

            if (cookieStore.hasAccessToken()) {
                logger.debug("MFA completed with access token already present");
                synchronized (stateLock) {
                    if (authGeneration == gen) {
                        setAuthStateLocked(AuthState.AUTHENTICATED, "Authenticated");
                    }
                }
            } else if (cookieStore.hasRefreshCredentials() && apiClient.getAuthToken()) {
                logger.debug("MFA completed and access token obtained via GET /auth/token");
                synchronized (stateLock) {
                    if (authGeneration == gen) {
                        setAuthStateLocked(AuthState.AUTHENTICATED, "Authenticated");
                    }
                }
            } else {
                logger.debug("MFA completed; performing trusted login to obtain access token");
                synchronized (stateLock) {
                    if (authGeneration == gen) {
                        setAuthStateLocked(AuthState.UNAUTHENTICATED, "MFA completed; completing login");
                    }
                }
                performLogin(gen);
            }
        } finally {
            if (resetCounter != initialResetCount) {
                cookieStore.clearAll();
            }
            authInFlightLock.unlock();
        }
    }

    /**
     * Clears all stored tokens, trust cookies, and MFA state so the next login starts completely fresh.
     */
    public void resetAuth() {
        boolean hadAccess = cookieStore.hasAccessToken();
        logger.debug("Resetting authentication state (hadAccessToken={}, hadTrustCookie={})", hadAccess,
                cookieStore.hasTrustCookie());
        synchronized (stateLock) {
            authGeneration++;
            resetCounter++;
            stepUpToken = null;
            rateLimitUntilEpochMs = 0L;
            consecutiveRateLimits = 0;
            setAuthStateLocked(AuthState.UNAUTHENTICATED, "Authentication reset");
        }
        if (hadAccess) {
            apiClient.deleteAuthLogout();
        }
        cookieStore.clearAll();
    }

    private void performLogin(long gen) throws VerisureApiException {
        AuthLoginResult result = executeLoginCall(gen);
        if (result.authenticated()) {
            synchronized (stateLock) {
                if (authGeneration == gen) {
                    stepUpToken = null;
                    consecutiveRateLimits = 0;
                    setAuthStateLocked(AuthState.AUTHENTICATED, "Authenticated");
                }
            }
            return;
        }
        if (result.stepUpRequired()) {
            String msg = "MFA verification required. Open /verisure in your browser or use openhab:verisure console command.";
            synchronized (stateLock) {
                if (authGeneration == gen) {
                    stepUpToken = result.stepUpToken();
                    setAuthStateLocked(AuthState.MFA_PENDING, msg);
                }
            }
            throw new VerisureMfaRequiredException(msg, false);
        }
        synchronized (stateLock) {
            if (authGeneration == gen) {
                setAuthStateLocked(AuthState.AUTH_FAILED, "Login failed");
            }
        }
        throw new VerisureAuthException("Login failed without access token");
    }

    private AuthLoginResult executeLoginCall(long gen) throws VerisureApiException {
        final String user;
        final String pwd;
        synchronized (stateLock) {
            user = this.username;
            pwd = this.password;
        }
        try {
            return apiClient.postAuthLogin(user, pwd);
        } catch (VerisureRateLimitException e) {
            recordRateLimit(e);
            throw e;
        } catch (VerisureAuthException e) {
            synchronized (stateLock) {
                if (authGeneration == gen) {
                    setAuthStateLocked(AuthState.AUTH_FAILED, "Authentication failed: check username and password");
                }
            }
            throw e;
        }
    }

    private void checkRateLimit() throws VerisureRateLimitException {
        long remaining = getRateLimitRemainingSeconds();
        if (remaining > 0) {
            logger.debug("Blocking API call due to active rate-limit backoff ({}s remaining)", remaining);
            throw new VerisureRateLimitException("Verisure API rate-limited; retry after " + remaining + "s", 429,
                    "RATE_LIMIT_BACKOFF", remaining);
        }
    }

    private void recordRateLimit(VerisureRateLimitException e) {
        synchronized (stateLock) {
            int index = Math.min(consecutiveRateLimits, RATE_LIMIT_BACKOFF_SECONDS.length - 1);
            consecutiveRateLimits++;
            long backoff = RATE_LIMIT_BACKOFF_SECONDS[index];
            long delaySeconds = Math.max(backoff, e.getRetryAfterSeconds());
            rateLimitUntilEpochMs = System.currentTimeMillis() + delaySeconds * 1000L;
            statusMessage = "Rate limited by Verisure API; backing off for " + delaySeconds + "s";
            logger.debug("Recorded rate limit #{} (serverRetryAfter={}s, effectiveBackoff={}s)", consecutiveRateLimits,
                    e.getRetryAfterSeconds(), delaySeconds);
        }
    }

    private void setAuthStateLocked(AuthState newState, String newMessage) {
        AuthState previous = this.authState;
        this.authState = newState;
        this.statusMessage = newMessage;
        if (previous != newState) {
            logger.debug("Auth state changed: {} -> {} ({})", previous, newState, newMessage);
        }
    }
}
