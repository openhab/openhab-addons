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

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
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
import jakarta.ws.rs.core.HttpHeaders;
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
    private final StringWriter body = new StringWriter();

    @BeforeEach
    void captureResponseBody() throws IOException {
        when(response.getWriter()).thenReturn(new PrintWriter(body));
    }

    @Test
    void unauthenticatedRequestsCannotStartWebRtcOrAccessSipControls() throws Exception {
        BundleContext bundleContext = requireNonNull(mock(BundleContext.class));
        DahuaDoorHandlerFactory factory = requireNonNull(mock(DahuaDoorHandlerFactory.class));
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, () -> authFilter);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, () -> authFilter);
        when(request.isSecure()).thenReturn(true);

        webRtc.doPost(request, response);
        sip.doGet(request, response);
        sip.doPost(request, response);

        requireNonNull(verify(response, times(3))).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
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
        assertEquals("An openHAB user or administrator role is required", body.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = { HttpHeaders.AUTHORIZATION, "X-OPENHAB-TOKEN" })
    void rejectsHttpCredentialsBeforeCallingCore(String header) throws Exception {
        when(request.getHeader(header)).thenReturn("test-credentials");

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_FORBIDDEN);
        requireNonNull(verify(response, never())).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), anyString());
        assertEquals("HTTPS is required", body.toString());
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
    void returnsServiceUnavailableWhenAuthenticationFailsWithIoError() throws Exception {
        when(request.isSecure()).thenReturn(true);
        when(authFilter.getSecurityContext(request, false)).thenThrow(new IOException());

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        requireNonNull(verify(response, never())).setHeader(eq(HttpHeaders.WWW_AUTHENTICATE), anyString());
        assertEquals("Authentication service is unavailable", body.toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void rejectsAnonymousRequestsWithoutOriginHeaders(boolean secure) throws Exception {
        when(request.isSecure()).thenReturn(secure);
        when(authFilter.getSecurityContext(request, false)).thenReturn(new AnonymousUserSecurityContext());

        assertFalse(MediaRequestAuthorization.authorize(authFilter, request, response));

        requireNonNull(verify(response)).setStatus(HttpServletResponse.SC_FORBIDDEN);
        assertEquals("The request origin is not allowed", body.toString());
    }

    @Test
    void usesTheCurrentAuthenticationServiceWithoutRecreatingTheServlets() throws Exception {
        BundleContext bundleContext = requireNonNull(mock(BundleContext.class));
        DahuaDoorHandlerFactory factory = requireNonNull(mock(DahuaDoorHandlerFactory.class));
        AtomicReference<@Nullable AuthFilter> currentAuthFilter = new AtomicReference<>();
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, currentAuthFilter::get);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, currentAuthFilter::get);
        when(request.isSecure()).thenReturn(true);

        webRtc.doPost(request, response);
        sip.doGet(request, response);
        sip.doPost(request, response);
        requireNonNull(verify(response, times(3))).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);

        currentAuthFilter.set(authFilter);
        webRtc.doPost(request, response);
        sip.doGet(request, response);
        sip.doPost(request, response);
        requireNonNull(verify(response, times(3))).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        requireNonNull(verify(authFilter, times(3))).getSecurityContext(request, false);

        currentAuthFilter.set(null);
        webRtc.doPost(request, response);
        sip.doGet(request, response);
        sip.doPost(request, response);
        requireNonNull(verify(response, times(6))).setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        verifyNoMoreInteractions(authFilter);
        verifyNoInteractions(factory);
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
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, () -> authFilter);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, () -> authFilter);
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
