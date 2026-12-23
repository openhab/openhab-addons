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
package org.openhab.binding.dahuadoor.internal.media;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Applies openHAB API Security and same-origin checks to media requests.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class MediaRequestAuthorization {
    private static final Logger LOGGER = LoggerFactory.getLogger(MediaRequestAuthorization.class);
    private static final String OPENHAB_TOKEN_HEADER = "X-OPENHAB-TOKEN";
    private static final String HTTPS_REQUIRED = "HTTPS is required";
    private static final String AUTHENTICATION_UNAVAILABLE = "Authentication service is unavailable";

    private MediaRequestAuthorization() {
    }

    static boolean authorize(@Nullable AuthFilter authFilter, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (authFilter == null) {
            return reject(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, AUTHENTICATION_UNAVAILABLE);
        }

        boolean secure = request.isSecure();
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        boolean tokenHeaderPresent = request.getHeader(OPENHAB_TOKEN_HEADER) != null;
        boolean credentialsPresented = authorization != null || tokenHeaderPresent;
        if (!secure && credentialsPresented) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, HTTPS_REQUIRED);
        }

        SecurityContext context;
        try {
            context = authFilter.getSecurityContext(request, false);
        } catch (AuthenticationException | IllegalArgumentException e) {
            context = null;
        } catch (IOException e) {
            return reject(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, AUTHENTICATION_UNAVAILABLE);
        }
        boolean anonymous = context instanceof AnonymousUserSecurityContext;
        if (context == null || (anonymous && credentialsPresented)) {
            if (!secure) {
                return reject(response, HttpServletResponse.SC_FORBIDDEN, HTTPS_REQUIRED);
            }
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"openHAB\", charset=\"UTF-8\"");
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED, "Authentication is required");
        }
        if (!anonymous) {
            if (!secure) {
                return reject(response, HttpServletResponse.SC_FORBIDDEN, HTTPS_REQUIRED);
            }
            if (!context.isUserInRole(Role.USER) && !context.isUserInRole(Role.ADMIN)) {
                return reject(response, HttpServletResponse.SC_FORBIDDEN,
                        "An openHAB user or administrator role is required");
            }
        }

        boolean explicitToken = tokenHeaderPresent
                || (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length()));
        if (!hasTrustedOrigin(request, explicitToken)) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN, "The request origin is not allowed");
        }
        return true;
    }

    private static boolean reject(HttpServletResponse response, int status, String reason) throws IOException {
        LOGGER.debug("Dahua Door media request rejected ({}): {}", status, reason);
        response.setStatus(status);
        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write(reason);
        return false;
    }

    private static boolean hasTrustedOrigin(HttpServletRequest request, boolean explicitToken) {
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if ("same-origin".equals(fetchSite)) {
            // The browser knows the public origin even when a reverse proxy rewrites the request host.
            return true;
        }
        if ("same-site".equals(fetchSite) || "cross-site".equals(fetchSite)) {
            return false;
        }

        String origin = request.getHeader("Origin");
        if (origin != null) {
            return matchesOrigin(request, origin);
        }
        String referer = request.getHeader("Referer");
        return referer != null ? matchesOrigin(request, referer) : explicitToken;
    }

    private static boolean matchesOrigin(HttpServletRequest request, String value) {
        try {
            URI source = new URI(value);
            String scheme = request.getScheme();
            int port = request.getServerPort();
            URI target = new URI(scheme, null, request.getServerName(), port, null, null, null);
            String host = source.getHost();
            int sourcePort = source.getPort() != -1 ? source.getPort() : ("https".equalsIgnoreCase(scheme) ? 443 : 80);
            return host != null && source.getRawUserInfo() == null && host.equalsIgnoreCase(target.getHost())
                    && scheme.equalsIgnoreCase(source.getScheme()) && sourcePort == port;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
