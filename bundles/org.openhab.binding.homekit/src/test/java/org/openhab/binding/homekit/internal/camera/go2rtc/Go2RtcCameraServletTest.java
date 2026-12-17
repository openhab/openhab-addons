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
package org.openhab.binding.homekit.internal.camera.go2rtc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Dictionary;
import java.util.List;

import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.homekit.internal.camera.go2rtc.Go2RtcCameraServlet.BrowserStreamProvider.CredentialsPolicy;
import org.openhab.core.auth.AuthenticationException;
import org.openhab.core.io.rest.auth.AnonymousUserSecurityContext;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.net.NetworkAddressService;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

import jakarta.servlet.ReadListener;
import jakarta.servlet.Servlet;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Tests that every registered camera is served, and that a missing camera is not turned into a container error page.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 * @author Andrew Fiddian-Green - Apply API Security and require HTTPS for camera credentials
 */
class Go2RtcCameraServletTest {

    @Test
    void servesEveryRegisteredCamera() throws Exception {
        Go2RtcCameraServlet servlet = servlet();
        allowAnonymous(servlet);
        servlet.addProvider("55bcd1cd8b1e", provider());
        servlet.addProvider("6cb70c2223a0", provider());

        Captured first = get(servlet, "/55bcd1cd8b1e", "/homekit/camera/55bcd1cd8b1e");
        Captured second = get(servlet, null, "/homekit/camera/6cb70c2223a0");

        assertEquals(HttpServletResponse.SC_OK, first.status);
        assertEquals(HttpServletResponse.SC_OK, second.status);
        assertTrue(first.body.contains("<video"));
        assertTrue(second.body.contains("<video"));
        verify(first.response, never()).sendError(anyInt());
        verify(second.response, never()).sendError(anyInt());
    }

    @Test
    void missingCameraDoesNotDispatchAnErrorPage() throws Exception {
        Captured captured = get(servlet(), "/6cb70c2223a0", "/homekit/camera/6cb70c2223a0");

        assertEquals(HttpServletResponse.SC_NOT_FOUND, captured.status);
        verify(captured.response, never()).sendError(anyInt());
        verify(captured.response, never()).sendError(anyInt(), anyString());
    }

    @SuppressWarnings("unchecked")
    @Test
    void aliasFollowsProviderLifecycle() {
        BundleContext bundleContext = mock(BundleContext.class);
        List<ServiceRegistration<Servlet>> registrations = new ArrayList<>();
        when(bundleContext.registerService(eq(Servlet.class), any(Servlet.class), any(Dictionary.class)))
                .thenAnswer(invocation -> {
                    ServiceRegistration<Servlet> registration = mock(ServiceRegistration.class);
                    registrations.add(registration);
                    return registration;
                });
        Go2RtcCameraServlet servlet = new Go2RtcCameraServlet(mock(NetworkAddressService.class), bundleContext);
        Go2RtcCameraServlet.BrowserStreamProvider provider = provider();
        servlet.addProvider("55bcd1cd8b1e", provider);
        servlet.removeProvider("55bcd1cd8b1e", provider);
        servlet.addProvider("55bcd1cd8b1e", provider);
        assertEquals(2, registrations.size());
        verify(registrations.get(0)).unregister();
        verify(registrations.get(1), never()).unregister();
        servlet.deactivate();
        verify(registrations.get(1)).unregister();
    }

    @Test
    void loginRequiredRejectsMissingAndAnonymousCredentials() throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        Go2RtcCameraServlet servlet = servlet();
        servlet.setAuthFilter(filter);
        Go2RtcCameraServlet.BrowserStreamProvider provider = loginProvider();
        servlet.addProvider("55bcd1cd8b1e", provider);

        when(filter.getSecurityContext(any(HttpServletRequest.class), eq(false))).thenReturn(null);
        Captured none = get(servlet, null, "/homekit/camera/55bcd1cd8b1e");
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, none.status);
        verify(none.response).setHeader(eq("WWW-Authenticate"), startsWith("Basic"));

        when(filter.getSecurityContext(any(HttpServletRequest.class), eq(false)))
                .thenReturn(new AnonymousUserSecurityContext());
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);
        assertNotReached(provider);
    }

    @Test
    void loginRequiredAcceptsValidUserAndThrottlesBadCredentials() throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        Go2RtcCameraServlet servlet = servlet();
        servlet.setAuthFilter(filter);
        servlet.addProvider("55bcd1cd8b1e", loginProvider());

        when(filter.getSecurityContext(any(HttpServletRequest.class), eq(false)))
                .thenReturn(mock(SecurityContext.class));
        assertEquals(HttpServletResponse.SC_OK, get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);

        when(filter.getSecurityContext(any(HttpServletRequest.class), eq(false)))
                .thenThrow(new AuthenticationException("bad"));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);
        assertEquals(429, get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);
    }

    @Test
    void loginRequiredFailsClosedWithoutAuthService() throws Exception {
        Go2RtcCameraServlet servlet = servlet();
        Go2RtcCameraServlet.BrowserStreamProvider required = loginProvider();
        servlet.addProvider("55bcd1cd8b1e", required);
        assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);
        assertNotReached(required);

        Go2RtcCameraServlet inherited = servlet();
        Go2RtcCameraServlet.BrowserStreamProvider provider = mockProvider(false);
        inherited.addProvider("55bcd1cd8b1e", provider);
        assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                get(inherited, null, "/homekit/camera/55bcd1cd8b1e").status);
        assertNotReached(provider);
    }

    @Test
    void unsetRequiresCredentialsInheritsCorePolicy() throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        Go2RtcCameraServlet servlet = servlet();
        servlet.setAuthFilter(filter);
        Go2RtcCameraServlet.BrowserStreamProvider provider = mockProvider(false);
        servlet.addProvider("55bcd1cd8b1e", provider);
        // Implicit User Role and Trusted Networks are both represented as an anonymous context.
        doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                eq(false));

        assertEquals(HttpServletResponse.SC_OK, get(servlet, null, "/homekit/camera/55bcd1cd8b1e", false).status);
        verify(provider).openBrowserStream();

        doReturn(null).when(filter).getSecurityContext(any(HttpServletRequest.class), eq(false));
        for (String suffix : List.of("/webrtc", "/talk")) {
            Go2RtcCameraServlet denied = servlet();
            denied.setAuthFilter(filter);
            Go2RtcCameraServlet.BrowserStreamProvider signaling = mockProvider(false);
            denied.addProvider("55bcd1cd8b1e", signaling);
            Captured captured = post(denied, "/55bcd1cd8b1e" + suffix, true);
            assertEquals(HttpServletResponse.SC_UNAUTHORIZED, captured.status);
            verify(captured.response).setHeader(eq("WWW-Authenticate"), startsWith("Basic"));
            assertNotReached(signaling);
        }

        Go2RtcCameraServlet stricter = servlet();
        stricter.setAuthFilter(filter);
        Go2RtcCameraServlet.BrowserStreamProvider login = mockProvider(true);
        stricter.addProvider("55bcd1cd8b1e", login);
        doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                eq(false));
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, get(stricter, null, "/homekit/camera/55bcd1cd8b1e").status);
        assertNotReached(login);
    }

    @Test
    void neverPolicyServesWithoutCredentialPrompt() throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        Go2RtcCameraServlet servlet = servlet();
        servlet.setAuthFilter(filter);
        Go2RtcCameraServlet.BrowserStreamProvider provider = mockProvider(CredentialsPolicy.NEVER);
        servlet.addProvider("55bcd1cd8b1e", provider);

        doReturn(null).when(filter).getSecurityContext(any(HttpServletRequest.class), eq(false));
        Captured served = get(servlet, null, "/homekit/camera/55bcd1cd8b1e");
        assertEquals(HttpServletResponse.SC_OK, served.status);
        verify(served.response, never()).setHeader(eq("WWW-Authenticate"), any());
        verify(provider).openBrowserStream();

        doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                eq(false));
        assertEquals(HttpServletResponse.SC_OK, get(servlet, null, "/homekit/camera/55bcd1cd8b1e").status);
    }

    @Test
    void credentialsAreAcceptedOnlyOverHttps() throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                eq(false));
        Go2RtcCameraServlet servlet = servlet();
        servlet.setAuthFilter(filter);
        Go2RtcCameraServlet.BrowserStreamProvider provider = loginProvider();
        servlet.addProvider("55bcd1cd8b1e", provider);

        Captured insecure = get(servlet, null, "/homekit/camera/55bcd1cd8b1e", false);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, insecure.status);
        assertEquals("HTTPS is required", insecure.body);
        verify(insecure.response, never()).setHeader(eq("WWW-Authenticate"), any());
        assertNotReached(provider);

        for (String suffix : List.of("/webrtc", "/talk")) {
            Go2RtcCameraServlet signaling = servlet();
            AuthFilter signalingFilter = mock(AuthFilter.class);
            signaling.setAuthFilter(signalingFilter);
            Go2RtcCameraServlet.BrowserStreamProvider camera = loginProvider();
            signaling.addProvider("55bcd1cd8b1e", camera);
            Captured captured = post(signaling, "/55bcd1cd8b1e" + suffix, false,
                    "/webrtc".equals(suffix) ? "Basic dXNlcjpwYXNz" : null, "/talk".equals(suffix) ? "oh.token" : null);
            assertEquals(HttpServletResponse.SC_FORBIDDEN, captured.status);
            verify(captured.response, never()).setHeader(eq("WWW-Authenticate"), any());
            verify(signalingFilter, never()).getSecurityContext(any(), anyBoolean());
            assertNotReached(camera);
        }
    }

    @Test
    void signalingRoutesShareViewerAuthorization() throws Exception {
        for (String suffix : List.of("/webrtc", "/talk")) {
            AuthFilter filter = mock(AuthFilter.class);
            Go2RtcCameraServlet servlet = servlet();
            servlet.setAuthFilter(filter);
            Go2RtcCameraServlet.BrowserStreamProvider provider = loginProvider();
            servlet.addProvider("55bcd1cd8b1e", provider);

            doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                    eq(false));
            Captured rejected = post(servlet, "/55bcd1cd8b1e" + suffix, true);
            assertEquals(HttpServletResponse.SC_UNAUTHORIZED, rejected.status);
            assertNotReached(provider);

            doReturn(mock(SecurityContext.class)).when(filter).getSecurityContext(any(HttpServletRequest.class),
                    eq(false));
            Captured accepted = post(servlet, "/55bcd1cd8b1e" + suffix, true);
            assertEquals(HttpServletResponse.SC_OK, accepted.status);
            assertEquals(suffix.endsWith("talk") ? "talk-answer" : "video-answer", accepted.body);
            if (suffix.endsWith("talk")) {
                verify(provider).answerBrowserTalkOffer("offer");
                verify(provider, never()).answerBrowserOffer(any());
            } else {
                verify(provider).answerBrowserOffer("offer");
                verify(provider, never()).answerBrowserTalkOffer(any());
            }
        }
    }

    private static Go2RtcCameraServlet.BrowserStreamProvider loginProvider() throws InterruptedException, IOException {
        return mockProvider(true);
    }

    private static Go2RtcCameraServlet.BrowserStreamProvider mockProvider(boolean requiresLogin)
            throws InterruptedException, IOException {
        return mockProvider(requiresLogin ? CredentialsPolicy.ALWAYS : CredentialsPolicy.DEFAULT);
    }

    private static Go2RtcCameraServlet.BrowserStreamProvider mockProvider(CredentialsPolicy policy)
            throws InterruptedException, IOException {
        Go2RtcCameraServlet.BrowserStreamProvider provider = mock(Go2RtcCameraServlet.BrowserStreamProvider.class);
        when(provider.getCredentialsPolicy()).thenReturn(policy);
        doReturn(true).when(provider).openBrowserStream();
        doReturn("video-answer").when(provider).answerBrowserOffer(any());
        doReturn("talk-answer").when(provider).answerBrowserTalkOffer(any());
        return provider;
    }

    private static void allowAnonymous(Go2RtcCameraServlet servlet) throws Exception {
        AuthFilter filter = mock(AuthFilter.class);
        doReturn(new AnonymousUserSecurityContext()).when(filter).getSecurityContext(any(HttpServletRequest.class),
                eq(false));
        servlet.setAuthFilter(filter);
    }

    private static void assertNotReached(Go2RtcCameraServlet.BrowserStreamProvider provider) throws Exception {
        verify(provider, never()).openBrowserStream();
        verify(provider, never()).answerBrowserOffer(any());
        verify(provider, never()).answerBrowserTalkOffer(any());
    }

    private static Go2RtcCameraServlet servlet() {
        return new Go2RtcCameraServlet(mock(NetworkAddressService.class), mock(BundleContext.class));
    }

    private static Go2RtcCameraServlet.BrowserStreamProvider provider() {
        return new Go2RtcCameraServlet.BrowserStreamProvider() {
            @Override
            public boolean openBrowserStream() {
                return true;
            }

            @Override
            public String answerBrowserOffer(String offer) {
                return null;
            }

            @Override
            public String answerBrowserTalkOffer(String offer) {
                return null;
            }
        };
    }

    private static Captured get(Go2RtcCameraServlet servlet, @Nullable String pathInfo, String requestUri)
            throws Exception {
        return get(servlet, pathInfo, requestUri, true);
    }

    private static Captured get(Go2RtcCameraServlet servlet, @Nullable String pathInfo, String requestUri,
            boolean secure) throws Exception {
        return exchange(servlet, false, pathInfo, requestUri, secure, null, null);
    }

    private static Captured post(Go2RtcCameraServlet servlet, String pathInfo, boolean secure) throws Exception {
        return post(servlet, pathInfo, secure, null, null);
    }

    private static Captured post(Go2RtcCameraServlet servlet, String pathInfo, boolean secure,
            @Nullable String authorization, @Nullable String apiToken) throws Exception {
        return exchange(servlet, true, pathInfo, "/homekit/camera" + pathInfo, secure, authorization, apiToken);
    }

    private static Captured exchange(Go2RtcCameraServlet servlet, boolean post, @Nullable String pathInfo,
            String requestUri, boolean secure, @Nullable String authorization, @Nullable String apiToken)
            throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getPathInfo()).thenReturn(pathInfo);
        when(request.getRequestURI()).thenReturn(requestUri);
        when(request.getContextPath()).thenReturn("");
        when(request.getRemoteAddr()).thenReturn("192.168.0.10");
        when(request.isSecure()).thenReturn(secure);
        if (authorization != null) {
            when(request.getHeader("Authorization")).thenReturn(authorization);
        }
        if (apiToken != null) {
            when(request.getHeader("X-OPENHAB-TOKEN")).thenReturn(apiToken);
        }
        if (post) {
            when(request.getInputStream()).thenReturn(sdpOffer("offer"));
        }
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter body = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        if (post) {
            servlet.doPost(request, response);
        } else {
            servlet.doGet(request, response);
        }
        ArgumentCaptor<Integer> status = ArgumentCaptor.forClass(Integer.class);
        verify(response).setStatus(status.capture());
        return new Captured(response, status.getValue(), body.toString());
    }

    private static ServletInputStream sdpOffer(String sdp) {
        ByteArrayInputStream in = new ByteArrayInputStream(sdp.getBytes(StandardCharsets.UTF_8));
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
            }

            @Override
            public int read() {
                return in.read();
            }
        };
    }

    private record Captured(HttpServletResponse response, int status, String body) {
    }
}
