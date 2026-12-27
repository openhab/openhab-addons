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

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Creates mocked requests that follow the servlet API like Jetty does: the body can be read through either
 * {@link HttpServletRequest#getInputStream()} or {@link HttpServletRequest#getReader()}, but switching from one to the
 * other throws an {@link IllegalStateException}.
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
        final Charset charset = encoding == null ? StandardCharsets.ISO_8859_1 : Charset.forName(encoding);
        final BufferedReader reader = new BufferedReader(new InputStreamReader(in, charset));

        final AtomicReference<String> accessor = new AtomicReference<>("");
        when(req.getInputStream()).thenAnswer(invocation -> {
            if ("READER".equals(accessor.get())) {
                throw new IllegalStateException("READER");
            }
            accessor.set("STREAM");
            return stream;
        });
        when(req.getReader()).thenAnswer(invocation -> {
            if ("STREAM".equals(accessor.get())) {
                throw new IllegalStateException("STREAM");
            }
            accessor.set("READER");
            return reader;
        });
        return req;
    }
}
