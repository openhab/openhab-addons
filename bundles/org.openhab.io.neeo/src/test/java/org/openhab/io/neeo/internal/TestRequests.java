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
package org.openhab.io.neeo.internal;

import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Creates mocked requests that, like Jetty, allow the body to be read only once and refuse
 * {@link HttpServletRequest#getReader()} after {@link HttpServletRequest#getInputStream()} (and vice versa)
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
final class TestRequests {

    private TestRequests() {
    }

    static HttpServletRequest request(@Nullable String pathInfo, byte[] body, @Nullable String encoding)
            throws IOException {
        final HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getPathInfo()).thenReturn(pathInfo);
        when(req.getCharacterEncoding()).thenReturn(encoding);
        when(req.getRequestURL()).thenReturn(new StringBuffer("http://localhost:8080/neeo" + pathInfo));

        final ByteArrayInputStream in = new ByteArrayInputStream(body);
        final ServletInputStream stream = new ServletInputStream() {
            @Override
            public int read() {
                return in.read();
            }

            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(@Nullable ReadListener readListener) {
            }
        };
        when(req.getInputStream()).thenReturn(stream);
        when(req.getReader()).thenThrow(new IllegalStateException("STREAM"));
        return req;
    }
}
