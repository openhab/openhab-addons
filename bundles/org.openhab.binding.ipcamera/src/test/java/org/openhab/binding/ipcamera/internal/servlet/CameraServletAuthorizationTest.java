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
package org.openhab.binding.ipcamera.internal.servlet;

import static org.mockito.Mockito.*;
import static org.openhab.binding.ipcamera.internal.IpCameraBindingConstants.FFMPEG_UPLOAD_HEADER;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ipcamera.internal.handler.IpCameraHandler;
import org.openhab.core.io.rest.auth.AuthFilter;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.ops4j.pax.web.service.http.HttpService;

import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Verifies that media reads and FFmpeg callbacks use their respective authorization mechanisms.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
class CameraServletAuthorizationTest {
    private final IpCameraHandler handler = mock(IpCameraHandler.class);
    private final AuthFilter authFilter = mock(AuthFilter.class);

    @Test
    void anAllowedIpStillNeedsOpenHabAuthorizationForMedia() throws Exception {
        CameraServlet servlet = createServlet();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.isSecure()).thenReturn(true);
        when(request.getPathInfo()).thenReturn("/ipcamera.jpg");
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet.doGet(request, response);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(handler, never()).getSnapshot();
    }

    @Test
    void rejectsFfmpegUploadsWithoutTheUploadToken() throws Exception {
        CameraServlet servlet = createServlet();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getPathInfo()).thenReturn("/snapshot.jpg");
        HttpServletResponse response = mock(HttpServletResponse.class);

        servlet.doPost(request, response);

        verify(response).setStatus(HttpServletResponse.SC_FORBIDDEN);
        verify(request, never()).getInputStream();
    }

    @Test
    void acceptsFfmpegUploadsWithTheUploadToken() throws Exception {
        CameraServlet servlet = createServlet();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getPathInfo()).thenReturn("/snapshot.jpg");
        when(request.getHeader(FFMPEG_UPLOAD_HEADER)).thenReturn("upload-token");
        ServletInputStream input = mock(ServletInputStream.class);
        byte[] image = { 1, 2, 3 };
        when(input.readAllBytes()).thenReturn(image);
        when(request.getInputStream()).thenReturn(input);

        servlet.doPost(request, mock(HttpServletResponse.class));

        verify(handler).processSnapshot(image);
        verifyNoInteractions(authFilter);
    }

    private CameraServlet createServlet() {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("ipcamera:onvif:front-door"));
        when(handler.getThing()).thenReturn(thing);
        when(handler.getWhiteList()).thenReturn("DISABLE");
        return new CameraServlet(handler, mock(HttpService.class), authFilter, "upload-token");
    }
}
