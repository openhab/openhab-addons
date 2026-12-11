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

import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.dahuadoor.internal.DahuaDoorHandlerFactory;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.osgi.framework.BundleContext;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Verifies that the WebRTC and SIP servlets authorize requests before resolving streams and calls.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class MediaAuthorizationTest {
    @Test
    void unauthenticatedRequestsCannotStartWebRtcOrAccessSipControls() throws Exception {
        AuthFilter authFilter = mock(AuthFilter.class);
        BundleContext bundleContext = mock(BundleContext.class);
        DahuaDoorHandlerFactory factory = mock(DahuaDoorHandlerFactory.class);
        PlayStreamServlet webRtc = new PlayStreamServlet(bundleContext, factory, authFilter);
        SipCallControlServlet sip = new SipCallControlServlet(bundleContext, factory, authFilter);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.isSecure()).thenReturn(true);

        HttpServletResponse webRtcResponse = mock(HttpServletResponse.class);
        HttpServletResponse sipGetResponse = mock(HttpServletResponse.class);
        HttpServletResponse sipPostResponse = mock(HttpServletResponse.class);
        webRtc.doPost(request, webRtcResponse);
        sip.doGet(request, sipGetResponse);
        sip.doPost(request, sipPostResponse);

        verify(webRtcResponse).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(sipGetResponse).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(sipPostResponse).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(request, never()).getSession();
        verify(request, never()).getInputStream();
        verifyNoInteractions(factory);
    }
}
