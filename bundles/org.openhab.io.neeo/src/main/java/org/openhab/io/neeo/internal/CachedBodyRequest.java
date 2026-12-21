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

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A {@link HttpServletRequestWrapper} that reads the request body once and serves it again from memory. Both
 * {@link #getInputStream()} and {@link #getReader()} can then be called, any number of times and in any order, which
 * the servlet API does not allow on the original request (it throws an {@link IllegalStateException}).
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class CachedBodyRequest extends HttpServletRequestWrapper {

    private final byte[] body;

    /**
     * Reads the body of the given request
     *
     * @param request the non-null request
     * @throws IOException if the body cannot be read
     */
    public CachedBodyRequest(HttpServletRequest request) throws IOException {
        super(request);
        Objects.requireNonNull(request, "request cannot be null");
        body = request.getInputStream().readAllBytes();
    }

    /**
     * Returns the body as a string, using the request character encoding (UTF-8 if none)
     *
     * @return the non-null, possibly empty body
     */
    public String getBody() {
        return new String(body, getCharset());
    }

    @Override
    public ServletInputStream getInputStream() {
        final ByteArrayInputStream in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return in.read();
            }

            @Override
            public int read(byte @Nullable [] b, int off, int len) {
                return in.read(Objects.requireNonNull(b), off, len);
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
                throw new UnsupportedOperationException("Asynchronous reading is not supported");
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), getCharset()));
    }

    private Charset getCharset() {
        final String encoding = getCharacterEncoding();
        if (encoding != null && !encoding.isBlank()) {
            try {
                return Charset.forName(encoding);
            } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                // fall through to the JSON default
            }
        }
        return StandardCharsets.UTF_8;
    }
}
