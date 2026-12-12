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
package org.openhab.binding.shelly.internal.manager;

import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.SHELLY_MANAGER_URI;
import static org.openhab.binding.shelly.internal.manager.ShellyManagerConstants.UTF_8;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Uses openHAB's OAuth authorization code flow to establish an administrator session for Shelly Manager.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class ShellyManagerAuth {
    static final String LOGIN_URI = SHELLY_MANAGER_URI + "/login";
    static final String CSRF_PARAMETER = "shellyManagerCsrf";
    static final String CSRF_PLACEHOLDER = "{{shellyManagerCsrf}}";
    private static final String PENDING_LOGIN = ShellyManagerAuth.class.getName() + ".pending";
    private static final String ADMIN_SESSION = ShellyManagerAuth.class.getName() + ".admin";
    private static final String TOKEN_HEADER = "X-OPENHAB-TOKEN";
    private static final int LOGIN_TIMEOUT_SECONDS = 300;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    private static final String START_PAGE = """
            <!DOCTYPE html><html lang="en"><head><meta charset="UTF-8"><title>Shelly Manager</title></head>
            <body><p>Signing in to openHAB…</p><script>
            const redirect = location.origin + location.pathname;
            const params = new URLSearchParams({
                response_type: 'code', client_id: redirect, redirect_uri: redirect, scope: 'admin',
                code_challenge_method: 'S256', code_challenge: '%s', state: '%s'
            });
            location.replace('/auth?' + params);
            </script></body></html>
            """;

    private static final String CALLBACK_PAGE = """
            <!DOCTYPE html><html lang="en"><head><meta charset="UTF-8"><title>Shelly Manager</title></head>
            <body><p id="message">Signing in to openHAB…</p><a href="/shelly/manager/login">Sign in again</a><script>
            const redirect = location.origin + location.pathname;
            const callback = new URLSearchParams(location.search);
            history.replaceState(null, '', location.pathname);
            const params = new URLSearchParams({
                grant_type: 'authorization_code', client_id: redirect, redirect_uri: redirect,
                code: callback.get('code'), code_verifier: '%s'
            });
            (async () => {
                const exchange = await fetch('/rest/auth/token', {
                    method: 'POST', body: params, redirect: 'error'
                });
                if (!exchange.ok) throw new Error();
                const token = (await exchange.json()).access_token;
                if (typeof token !== 'string' || !token) throw new Error();
                const login = await fetch(location.pathname, {
                    method: 'POST', redirect: 'error',
                    headers: { 'X-OPENHAB-TOKEN': token, 'X-Shelly-Login-State': callback.get('state') }
                });
                if (!login.ok) throw new Error();
                location.replace('/shelly/manager');
            })().catch(() => {
                document.getElementById('message').textContent = 'Sign in with an openHAB administrator account.';
            });
            </script></body></html>
            """;

    private final AuthFilter authFilter;

    private record PendingLogin(String state, String verifier, Instant expiresAt) {
        boolean matches(@Nullable String providedState) {
            return state.equals(providedState) && Instant.now().isBefore(expiresAt);
        }
    }

    private record AdminSession(String token, String csrfToken) {
    }

    ShellyManagerAuth(AuthFilter authFilter) {
        this.authFilter = authFilter;
    }

    static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return BASE64.encodeToString(bytes);
    }

    @Nullable
    String csrfToken(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(ADMIN_SESSION) instanceof AdminSession admin) {
            if (isAdministrator(admin.token())) {
                return admin.csrfToken();
            }
            session.removeAttribute(ADMIN_SESSION);
        }
        return null;
    }

    void handleLogin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        switch (request.getMethod()) {
            case "GET" -> renderLogin(request, response);
            case "POST" -> completeLogin(request, response);
            default -> response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        }
    }

    private void renderLogin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String page;
        if (request.getParameter("code") != null) {
            HttpSession session = request.getSession(false);
            if (session == null || !(session.getAttribute(PENDING_LOGIN) instanceof PendingLogin pending)
                    || !pending.matches(request.getParameter("state"))) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            page = CALLBACK_PAGE.formatted(pending.verifier());
        } else if (request.getParameter("error") != null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        } else {
            String state = randomToken();
            String verifier = randomToken();
            request.getSession().setAttribute(PENDING_LOGIN,
                    new PendingLogin(state, verifier, Instant.now().plusSeconds(LOGIN_TIMEOUT_SECONDS)));
            page = START_PAGE.formatted(challenge(verifier), state);
        }
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("X-Frame-Options", "DENY");
        response.setContentType("text/html");
        response.setCharacterEncoding(UTF_8);
        response.getWriter().write(page);
    }

    private void completeLogin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(PENDING_LOGIN) instanceof PendingLogin pending)
                || !pending.matches(request.getHeader("X-Shelly-Login-State"))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        session.removeAttribute(PENDING_LOGIN);
        String token = request.getHeader(TOKEN_HEADER);
        if (token == null || !isAdministrator(token)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        request.changeSessionId();
        session.setAttribute(ADMIN_SESSION, new AdminSession(token, randomToken()));
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    private boolean isAdministrator(String token) {
        try {
            SecurityContext context = authFilter.getSecurityContext(token);
            return context != null && context.getUserPrincipal() != null && context.isUserInRole(Role.ADMIN);
        } catch (AuthenticationException | IllegalArgumentException e) {
            return false;
        }
    }

    private static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return BASE64.encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
