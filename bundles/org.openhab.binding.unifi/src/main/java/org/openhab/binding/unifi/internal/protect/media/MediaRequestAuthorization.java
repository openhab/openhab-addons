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
package org.openhab.binding.unifi.internal.protect.media;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Applies openHAB API Security to media requests without accepting credentials over HTTP.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
final class MediaRequestAuthorization {
    private static final String OPENHAB_TOKEN_HEADER = "X-OPENHAB-TOKEN";

    private MediaRequestAuthorization() {
    }

    static boolean authorize(AuthFilter authFilter, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        boolean secure = request.isSecure();
        boolean credentialsPresented = request.getHeader(HttpHeaders.AUTHORIZATION) != null
                || request.getHeader(OPENHAB_TOKEN_HEADER) != null;
        if (!secure && credentialsPresented) {
            return rejectInsecure(response);
        }

        SecurityContext context;
        try {
            context = authFilter.getSecurityContext(request, false);
        } catch (AuthenticationException | IllegalArgumentException e) {
            context = null;
        }
        boolean anonymous = context instanceof AnonymousUserSecurityContext;
        if (anonymous && !credentialsPresented) {
            return true;
        }
        if (!secure) {
            return rejectInsecure(response);
        }
        if (context != null && !anonymous) {
            if (context.isUserInRole(Role.USER) || context.isUserInRole(Role.ADMIN)) {
                return true;
            }
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"openHAB\", charset=\"UTF-8\"");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        return false;
    }

    private static boolean rejectInsecure(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("text/plain;charset=UTF-8");
        response.getWriter().write("HTTPS is required");
        return false;
    }
}
