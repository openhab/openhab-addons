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
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Applies openHAB API Security and same-origin checks to media requests.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class MediaRequestAuthorization {
    private MediaRequestAuthorization() {
    }

    static boolean authorize(AuthFilter authFilter, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader("Cache-Control", "no-store");
        boolean secure = request.isSecure();
        String authorization = request.getHeader("Authorization");
        boolean tokenHeaderPresent = request.getHeader("X-OPENHAB-TOKEN") != null;
        boolean credentialsPresented = authorization != null || tokenHeaderPresent;
        if (!secure && credentialsPresented) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }

        SecurityContext context;
        try {
            context = authFilter.getSecurityContext(request, false);
        } catch (AuthenticationException | IllegalArgumentException e) {
            context = null;
        }
        boolean anonymous = context instanceof AnonymousUserSecurityContext;
        if (context == null || (anonymous && credentialsPresented)) {
            if (secure) {
                response.setHeader("WWW-Authenticate", "Basic realm=\"openHAB\", charset=\"UTF-8\"");
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            } else {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            }
            return false;
        }

        boolean allowedRole = anonymous
                || (secure && (context.isUserInRole(Role.USER) || context.isUserInRole(Role.ADMIN)));
        boolean explicitToken = tokenHeaderPresent
                || (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length()));
        if (allowedRole && hasTrustedOrigin(request, explicitToken)) {
            return true;
        }

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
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
