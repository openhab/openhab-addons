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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.dahuadoor.internal.DahuaDoorHandlerFactory;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.auth.Role;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.osgi.framework.BundleContext;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Verifies that the WebRTC and SIP servlets authorize requests before resolving streams and calls.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class MediaAuthorizationTest {
    private final AuthFilter authFilter = requireNonNull(mock(AuthFilter.class));
    private final HttpServletRequest request = requireNonNull(mock(HttpServletRequest.class));
    private final HttpServletResponse response = requireNonNull(mock(HttpServletResponse.class));

    @Test
    void unauthenticatedRequestsCannotStartWebRtcOrAccessSipControls() throws Exception {
        BundleContext bundleContext = requireNonNull(mock(BundleContext.class));
        DahuaDoorHandlerFactory factory = requireNonNull(mock(DahuaDoorHandlerFactory.class));
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, authFilter);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, authFilter);
        when(request.isSecure()).thenReturn(true);

        HttpServletResponse webRtcResponse = requireNonNull(mock(HttpServletResponse.class));
        HttpServletResponse sipGetResponse = requireNonNull(mock(HttpServletResponse.class));
        HttpServletResponse sipPostResponse = requireNonNull(mock(HttpServletResponse.class));
        webRtc.doPost(request, webRtcResponse);
        sip.doGet(request, sipGetResponse);
        sip.doPost(request, sipPostResponse);

        requireNonNull(verify(webRtcResponse)).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        requireNonNull(verify(sipGetResponse)).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        requireNonNull(verify(sipPostResponse)).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        requireNonNull(verify(request, never())).getSession();
        requireNonNull(verify(request, never())).getInputStream();
        verifyNoInteractions(factory);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void permitsSameOriginAnonymousAccessWhenCoreAllowsIt(boolean secure) throws Exception {
        when(request.isSecure()).thenReturn(secure);
        when(request.getHeader("Sec-Fetch-Site")).thenReturn("same-origin");
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @ParameterizedTest
    @ValueSource(strings = { Role.USER, Role.ADMIN })
    void permitsAuthenticatedSameOriginHttpsRequestsWithAnAllowedRole(String role) throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("Basic test-credentials");
        when(request.getHeader("Sec-Fetch-Site")).thenReturn("same-origin");
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(role)).thenReturn(true);
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void rejectsAuthenticatedRequestsWithoutAnAllowedRole() throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Sec-Fetch-Site")).thenReturn("same-origin");
        when(authFilter.getSecurityContext(request, false)).thenReturn(mock(SecurityContext.class));

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @ParameterizedTest
    @ValueSource(strings = { "Authorization", "X-OPENHAB-TOKEN" })
    void rejectsHttpCredentialsBeforeCallingCore(String header) throws Exception {
        when(request.getHeader(header)).thenReturn("test-credentials");

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verifyNoInteractions(authFilter);
    }

    @ParameterizedTest
    @ValueSource(classes = { AuthenticationException.class, IllegalArgumentException.class })
    void challengesWhenCoreRejectsTheCredentials(Class<? extends Exception> failure) throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("Basic test-credentials");
        when(authFilter.getSecurityContext(request, false)).thenThrow(failure);

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setHeader(eq("WWW-Authenticate"), startsWith("Basic"));
        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Test
    void rejectsAnonymousFallbackWhenCredentialsWerePresented() throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("malformed-credentials");
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @ParameterizedTest
    @ValueSource(strings = { "same-site", "cross-site" })
    void rejectsCrossOriginBrowserRequestsBeforeStartingMedia(String fetchSite) throws Exception {
        BundleContext bundleContext = requireNonNull(mock(BundleContext.class));
        DahuaDoorHandlerFactory factory = requireNonNull(mock(DahuaDoorHandlerFactory.class));
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, authFilter);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, authFilter);
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Sec-Fetch-Site")).thenReturn(fetchSite);
        when(request.getHeader("Authorization")).thenReturn("Basic test-credentials");
        allowUserRole();

        webRtc.doPost(request, response);
        sip.doGet(request, response);
        sip.doPost(request, response);

        requireNonNull(verify(response, times(3))).setStatus(HttpServletResponse.SC_FORBIDDEN);
        requireNonNull(verify(request, never())).getSession();
        requireNonNull(verify(request, never())).getInputStream();
        verifyNoInteractions(factory);
    }

    @ParameterizedTest
    @CsvSource({ "Origin, https://openhab.example, true", "Origin, https://openhab.example:9443, false",
            "Origin, https://other.example, false", "Origin, null, false",
            "Referer, https://openhab.example/page, true" })
    void verifiesOriginOrRefererWhenFetchMetadataIsMissing(String header, String value, boolean allowed)
            throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("Basic test-credentials");
        when(request.getHeader(header)).thenReturn(value);
        when(request.getScheme()).thenReturn("https");
        when(request.getServerName()).thenReturn("openhab.example");
        when(request.getServerPort()).thenReturn(443);
        allowUserRole();

        assertEquals(allowed, MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    @Test
    void rejectsBrowserCachedCredentialsWithoutAnOriginSignal() throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader("Authorization")).thenReturn("Basic test-credentials");
        allowUserRole();

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_FORBIDDEN);
    }

    @ParameterizedTest
    @CsvSource({ "Authorization, Bearer test-token", "X-OPENHAB-TOKEN, test-token" })
    void permitsExplicitApiTokensWithoutBrowserOriginHeaders(String header, String value) throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(request.getHeader(header)).thenReturn(value);
        allowUserRole();

        assertTrue(MediaRequestAuthorization.authorize(authFilter, request, response));
    }

    private void allowUserRole() throws Exception {
        SecurityContext context = requireNonNull(mock(SecurityContext.class));
        when(context.isUserInRole(Role.USER)).thenReturn(true);
        when(authFilter.getSecurityContext(request, false)).thenReturn(context);
    }
}
