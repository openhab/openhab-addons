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
package org.openhab.binding.worxlandroid.internal.cloud;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Manages OAuth2 password login, single-flight token refresh, and proactive token renewal
 * for Positec cloud accounts (Worx, Kress, Landxcape).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class PositecAuthService {
    static final long REFRESH_MARGIN_SECONDS = 1800L;
    private static final long MIN_REFRESH_DELAY_SECONDS = 60L;
    private static final long INITIAL_RETRY_DELAY_SECONDS = 60L;
    private static final long MAX_RETRY_DELAY_SECONDS = 900L;
    private static final long REQUEST_TIMEOUT_SECONDS = 15L;

    private final Logger logger = LoggerFactory.getLogger(PositecAuthService.class);
    private final HttpClient httpClient;
    private final CloudType cloudType;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    private volatile @Nullable Consumer<String> tokenRefreshListener;
    private volatile @Nullable Consumer<PositecApiException> authFailureListener;

    private String username = "";
    private String password = "";
    private String accessToken = "";
    private String refreshToken = "";
    private Instant tokenExpiresAt = Instant.EPOCH;
    private long retryDelaySeconds = INITIAL_RETRY_DELAY_SECONDS;
    private volatile boolean disposed;
    private volatile @Nullable ScheduledFuture<?> refreshTask;

    public PositecAuthService(HttpClient httpClient, CloudType cloudType, ScheduledExecutorService scheduler) {
        this(httpClient, cloudType, scheduler, Clock.systemUTC());
    }

    public PositecAuthService(HttpClient httpClient, CloudType cloudType, ScheduledExecutorService scheduler,
            Clock clock) {
        this.httpClient = httpClient;
        this.cloudType = cloudType;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    public CloudType getCloudType() {
        return cloudType;
    }

    public void setTokenRefreshListener(@Nullable Consumer<String> listener) {
        this.tokenRefreshListener = listener;
    }

    public void setAuthFailureListener(@Nullable Consumer<PositecApiException> listener) {
        this.authFailureListener = listener;
    }

    /**
     * Authenticates with username and password using OAuth2 password grant and schedules proactive refresh.
     */
    public String authenticate(String username, String password) throws PositecApiException {
        synchronized (lock) {
            this.disposed = false;
            this.username = username;
            this.password = password;
            requestToken(Map.of("grant_type", "password", "client_id", cloudType.getClientId(), "scope", "*",
                    "username", username, "password", password));
            retryDelaySeconds = INITIAL_RETRY_DELAY_SECONDS;
            scheduleProactiveRefreshLocked();
            return accessToken;
        }
    }

    /**
     * Returns a valid access token, proactively refreshing if within {@link #REFRESH_MARGIN_SECONDS} of expiry.
     */
    public String getValidAccessToken() throws PositecApiException {
        boolean notify = false;
        String token;
        synchronized (lock) {
            if (accessToken.isEmpty()) {
                throw new PositecApiException("Not authenticated with Positec cloud", 401);
            }
            if (isRefreshNeededLocked()) {
                refreshLocked();
                notify = true;
            }
            token = accessToken;
        }
        if (notify) {
            notifyTokenRefreshed(token);
        }
        return token;
    }

    /**
     * Returns the currently cached access token without triggering network I/O.
     */
    public String getCachedAccessToken() {
        synchronized (lock) {
            return accessToken;
        }
    }

    /**
     * Forces an immediate single-flight token refresh and notifies the registered listener.
     */
    public String forceRefresh() throws PositecApiException {
        String token;
        synchronized (lock) {
            refreshLocked();
            token = accessToken;
        }
        notifyTokenRefreshed(token);
        return token;
    }

    public Instant getTokenExpiresAt() {
        synchronized (lock) {
            return tokenExpiresAt;
        }
    }

    public void dispose() {
        disposed = true;
        ScheduledFuture<?> task = refreshTask;
        refreshTask = null;
        if (task != null) {
            task.cancel(true);
        }
        tokenRefreshListener = null;
        authFailureListener = null;
    }

    private boolean isRefreshNeededLocked() {
        return !clock.instant().plusSeconds(REFRESH_MARGIN_SECONDS).isBefore(tokenExpiresAt);
    }

    private void refreshLocked() throws PositecApiException {
        if (disposed) {
            throw new PositecApiException("Authentication service has been disposed");
        }
        if (!refreshToken.isEmpty()) {
            try {
                logger.debug("Refreshing Positec OAuth2 access token for {}", cloudType.getId());
                requestToken(Map.of("grant_type", "refresh_token", "client_id", cloudType.getClientId(), "scope", "*",
                        "refresh_token", refreshToken));
                retryDelaySeconds = INITIAL_RETRY_DELAY_SECONDS;
                scheduleProactiveRefreshLocked();
                return;
            } catch (PositecApiException e) {
                if (!e.isAuthError() || username.isEmpty() || password.isEmpty()) {
                    throw e;
                }
                logger.debug("Refresh token rejected ({}), falling back to password grant", e.getHttpStatus());
            }
        }
        if (username.isEmpty() || password.isEmpty()) {
            throw new PositecApiException("Cannot refresh token without credentials", 401);
        }
        requestToken(Map.of("grant_type", "password", "client_id", cloudType.getClientId(), "scope", "*", "username",
                username, "password", password));
        retryDelaySeconds = INITIAL_RETRY_DELAY_SECONDS;
        scheduleProactiveRefreshLocked();
    }

    private void requestToken(Map<String, String> body) throws PositecApiException {
        String jsonBody = gson.toJson(body);
        String tokenUrl = CloudType.resolveLoopbackOverride("worxlandroid.authUrl", cloudType.getTokenUrl());
        Request request = httpClient.newRequest(tokenUrl).method(HttpMethod.POST).timeout(REQUEST_TIMEOUT_SECONDS,
                TimeUnit.SECONDS);
        request.headers(h -> {
            h.add(HttpHeader.ACCEPT, "application/json");
            h.add(HttpHeader.CONTENT_TYPE, "application/json");
        });
        request.body(new StringRequestContent("application/json", jsonBody, StandardCharsets.UTF_8));

        try {
            ContentResponse response = request.send();
            int status = response.getStatus();
            String content = response.getContentAsString();
            if (status != HttpStatus.OK_200) {
                throw new PositecApiException("OAuth2 token request failed with HTTP %d: %s".formatted(status, content),
                        status);
            }
            JsonObject json = JsonParser.parseString(content).getAsJsonObject();
            String newAccessToken = json.has("access_token") && !json.get("access_token").isJsonNull()
                    ? json.get("access_token").getAsString()
                    : "";
            if (newAccessToken.isBlank()) {
                throw new PositecApiException("OAuth2 token response missing access_token", status);
            }
            String newRefreshToken = json.has("refresh_token") && !json.get("refresh_token").isJsonNull()
                    ? json.get("refresh_token").getAsString()
                    : refreshToken;
            long expiresIn = json.has("expires_in") && !json.get("expires_in").isJsonNull()
                    ? json.get("expires_in").getAsLong()
                    : 3600L;

            this.accessToken = newAccessToken;
            this.refreshToken = newRefreshToken;
            this.tokenExpiresAt = clock.instant().plusSeconds(expiresIn);
            logger.debug("Obtained Positec access token for {}, expires in {}s", cloudType.getId(), expiresIn);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PositecApiException("OAuth2 token request interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new PositecApiException("OAuth2 token request failed: " + e.getMessage(), e);
        } catch (JsonSyntaxException | IllegalStateException e) {
            throw new PositecApiException("Invalid OAuth2 token response: " + e.getMessage(), e);
        }
    }

    private void scheduleProactiveRefreshLocked() {
        cancelRefreshTaskLocked();
        if (disposed) {
            return;
        }
        long secondsUntilExpiry = tokenExpiresAt.getEpochSecond() - clock.instant().getEpochSecond();
        long delaySeconds = Math.max(MIN_REFRESH_DELAY_SECONDS, secondsUntilExpiry - REFRESH_MARGIN_SECONDS);
        logger.debug("Scheduling proactive token refresh in {}s", delaySeconds);
        refreshTask = scheduler.schedule(this::runScheduledRefresh, delaySeconds, TimeUnit.SECONDS);
    }

    private void runScheduledRefresh() {
        String newToken = null;
        PositecApiException authError = null;
        synchronized (lock) {
            refreshTask = null;
            if (disposed) {
                return;
            }
            try {
                refreshLocked();
                newToken = accessToken;
            } catch (PositecApiException e) {
                if (e.isAuthError()) {
                    logger.warn("Proactive token refresh failed with auth error (HTTP {}): {}", e.getHttpStatus(),
                            e.getMessage());
                    authError = e;
                } else {
                    long delay = retryDelaySeconds;
                    retryDelaySeconds = Math.min(MAX_RETRY_DELAY_SECONDS, retryDelaySeconds * 2);
                    logger.warn("Proactive token refresh failed ({}), retrying in {}s", e.getMessage(), delay);
                    refreshTask = scheduler.schedule(this::runScheduledRefresh, delay, TimeUnit.SECONDS);
                }
            }
        }
        if (authError != null) {
            Consumer<PositecApiException> listener = authFailureListener;
            if (listener != null) {
                try {
                    listener.accept(authError);
                } catch (RuntimeException e) {
                    logger.warn("Error notifying auth failure listener: {}", e.getMessage());
                }
            }
        } else if (newToken != null) {
            notifyTokenRefreshed(newToken);
        }
    }

    private void cancelRefreshTaskLocked() {
        ScheduledFuture<?> task = refreshTask;
        if (task != null) {
            task.cancel(false);
            refreshTask = null;
        }
    }

    private void notifyTokenRefreshed(String newToken) {
        Consumer<String> listener = tokenRefreshListener;
        if (listener != null) {
            try {
                listener.accept(newToken);
            } catch (RuntimeException e) {
                logger.warn("Error notifying token refresh listener: {}", e.getMessage());
            }
        }
    }
}
