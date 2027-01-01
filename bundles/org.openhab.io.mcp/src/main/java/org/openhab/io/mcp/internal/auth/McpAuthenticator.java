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
package org.openhab.io.mcp.internal.auth;

import java.io.IOException;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.core.auth.Authentication;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.auth.UserApiTokenCredentials;
import org.openhab.core.auth.UserRegistry;
import org.openhab.io.mcp.internal.tools.McpToolUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Validates bearer tokens presented to the MCP server and checks whether the user is an admin.
 * Supports two token families:
 * <ul>
 * <li><b>{@code oh.*} API tokens</b> — validated directly via {@link UserRegistry}
 * (fast path, no HTTP round-trip).</li>
 * <li><b>openHAB-issued JWTs</b> — checked with an admin-only REST request to openHAB core.
 * This keeps us a pure resource server and avoids linking against core's internal
 * {@code JwtHelper}. The username is read from the token's {@code sub} claim.</li>
 * </ul>
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class McpAuthenticator {

    private static final String AUTH_HEADER = "Authorization";
    private static final String AUTH_ALT_HEADER = "X-OPENHAB-TOKEN";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String OH_TOKEN_PREFIX = "oh.";
    private static final Pattern JWT_SHAPE = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    /** Admin-only. Returns 200 for an admin, 403 for other users, 401 for a bad token. */
    private static final String ADMIN_PROBE_PATH = "/rest/logging/";
    private static final long PROBE_TIMEOUT_SECONDS = 5;
    private static final int PROBE_FAILED = -1;
    /** Each probe holds one of openHAB's 50 HTTP threads, and anyone can cause one. */
    private static final int MAX_CONCURRENT_PROBES = 20;

    private final Logger logger = LoggerFactory.getLogger(McpAuthenticator.class);

    private final UserRegistry userRegistry;
    private final HttpClient httpClient;
    private final String coreBaseUrl;
    private final Semaphore probes = new Semaphore(MAX_CONCURRENT_PROBES);

    public McpAuthenticator(UserRegistry userRegistry, HttpClient httpClient, String coreBaseUrl) {
        this.userRegistry = userRegistry;
        this.httpClient = httpClient;
        this.coreBaseUrl = coreBaseUrl.endsWith("/") ? coreBaseUrl.substring(0, coreBaseUrl.length() - 1) : coreBaseUrl;
    }

    /**
     * @return the user, or {@code null} if the token is missing or rejected
     * @throws TokenNotCheckedException if openHAB could not check the token
     */
    public @Nullable McpUser authenticate(HttpServletRequest request) throws TokenNotCheckedException {
        String path = request.getRequestURI();
        String token = extractToken(request);
        if (token == null) {
            logger.debug("Auth reject: {} {} — no Authorization/X-OPENHAB-TOKEN header", request.getMethod(), path);
            return null;
        }
        if (token.startsWith(OH_TOKEN_PREFIX)) {
            try {
                Authentication auth = userRegistry.authenticate(new UserApiTokenCredentials(token));
                McpUser user = new McpUser(auth.getUsername(), auth.getRoles().contains(Role.ADMIN));
                logger.debug("Auth accept: {} {} — oh.* token of {} chars (user={}, admin={})", request.getMethod(),
                        path, token.length(), user.name(), user.admin());
                return user;
            } catch (AuthenticationException e) {
                logger.debug("Auth reject: {} {} — oh.* token of {} chars rejected by UserRegistry: {}",
                        request.getMethod(), path, token.length(), e.getMessage());
                return null;
            }
        }
        // openHAB only takes oh.* tokens and JWTs, so anything else isn't worth a request.
        if (!JWT_SHAPE.matcher(token).matches()) {
            logger.debug("Auth reject: {} {} — token is neither oh.* nor a JWT", request.getMethod(), path);
            return null;
        }
        McpUser user = verifyViaRest(token);
        logger.debug("Auth {}: {} {} — JWT of {} chars via REST probe (admin={})", user != null ? "accept" : "reject",
                request.getMethod(), path, token.length(), user != null && user.admin());
        return user;
    }

    private @Nullable McpUser verifyViaRest(String token) throws TokenNotCheckedException {
        if (!probes.tryAcquire()) {
            throw new TokenNotCheckedException();
        }
        int status;
        try {
            status = probe(token);
        } finally {
            probes.release();
        }
        return switch (status) {
            case HttpStatus.OK_200 -> new McpUser(jwtSubject(token), true);
            case HttpStatus.FORBIDDEN_403 -> new McpUser(jwtSubject(token), false);
            case HttpStatus.UNAUTHORIZED_401 -> null;
            default -> throw new TokenNotCheckedException();
        };
    }

    /**
     * Reads the {@code sub} claim without checking the signature. Only call this after openHAB accepted the token.
     *
     * @return the username, or an empty string if the token has none
     */
    static String jwtSubject(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return "";
        }
        try {
            JsonNode sub = McpToolUtils.jackson().readTree(Base64.getUrlDecoder().decode(parts[1])).get("sub");
            return sub != null && sub.isTextual() ? sub.asText() : "";
        } catch (IllegalArgumentException | IOException e) {
            return "";
        }
    }

    /**
     * @return the HTTP status, or {@link #PROBE_FAILED} if the request failed
     */
    private int probe(String token) {
        try {
            ContentResponse resp = httpClient.newRequest(coreBaseUrl + ADMIN_PROBE_PATH).method(HttpMethod.GET)
                    .headers(h -> h.put(AUTH_HEADER, BEARER_PREFIX + token))
                    .timeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
            int status = resp.getStatus();
            if (status != HttpStatus.OK_200) {
                logger.debug("REST probe to {}{} returned {} {}", coreBaseUrl, ADMIN_PROBE_PATH, status,
                        resp.getReason());
            }
            return status;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.debug("REST probe interrupted for JWT validation");
            return PROBE_FAILED;
        } catch (TimeoutException | ExecutionException | RuntimeException e) {
            // Jetty's client fails a 401 that has no WWW-Authenticate header, and openHAB sends none.
            if (e.getCause() instanceof HttpResponseException failed) {
                return failed.getResponse().getStatus();
            }
            logger.debug("REST probe failed for JWT validation: {}", e.getMessage(), e);
            return PROBE_FAILED;
        }
    }

    /**
     * Too many checks are running, or openHAB didn't answer. Not a rejection: clients drop a rejected token.
     */
    public static class TokenNotCheckedException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static @Nullable String extractToken(HttpServletRequest request) {
        String auth = request.getHeader(AUTH_HEADER);
        String token = null;
        if (auth != null && auth.startsWith(BEARER_PREFIX)) {
            token = auth.substring(BEARER_PREFIX.length()).trim();
        } else {
            String alt = request.getHeader(AUTH_ALT_HEADER);
            if (alt != null) {
                token = alt.trim();
            }
        }
        // Core treats a token with spaces as no token at all, so the request would pass as anonymous.
        return token != null && !token.isEmpty() && token.chars().noneMatch(Character::isWhitespace) ? token : null;
    }
}
