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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A {@link HttpServletRequestWrapper} that captures the start of the request body (up to a maximum number of bytes)
 * so it can be logged, while the full body stays available to whoever handles the request. Only the captured part is
 * kept in memory: the rest is read from the original request as it is consumed.
 * <p>
 * The body is read from the original request through its input stream only. Like the original request, either
 * {@link #getInputStream()} or {@link #getReader()} can be used, not both.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class BodyCaptureRequest extends HttpServletRequestWrapper {

    private final int maxCapture;

    /** The start of the body: at most maxCapture + 1 bytes, the extra byte tells if the capture was truncated */
    private final byte[] head;

    /** The full body: the head followed by the rest of the original input stream */
    private final InputStream body;

    private @Nullable ServletInputStream inputStream;
    private @Nullable BufferedReader reader;

    /**
     * Captures the start of the body of the given request
     *
     * @param request the request
     * @param maxCapture the maximum number of bytes to capture
     * @throws IOException if the body cannot be read
     */
    public BodyCaptureRequest(HttpServletRequest request, int maxCapture) throws IOException {
        super(request);
        this.maxCapture = maxCapture;
        final ServletInputStream original = request.getInputStream();
        head = original.readNBytes(maxCapture + 1);
        body = new SequenceInputStream(new ByteArrayInputStream(head), original);
    }

    /**
     * Returns the captured start of the body as a string, using the request character encoding (UTF-8 if none). A
     * truncated capture ends with "...".
     *
     * @return the possibly empty captured body
     */
    public String getCapturedBody() {
        if (head.length > maxCapture) {
            return new String(head, 0, maxCapture, getCharset()) + "...";
        }
        return new String(head, getCharset());
    }

    @Override
    public ServletInputStream getInputStream() {
        if (reader != null) {
            throw new IllegalStateException("READER");
        }
        ServletInputStream in = inputStream;
        if (in == null) {
            in = new ServletInputStream() {
                private boolean finished;

                @Override
                public int read() throws IOException {
                    final int b = body.read();
                    finished = b == -1;
                    return b;
                }

                @Override
                public boolean isFinished() {
                    return finished;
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
            inputStream = in;
        }
        return in;
    }

    @Override
    public BufferedReader getReader() {
        if (inputStream != null) {
            throw new IllegalStateException("STREAM");
        }
        BufferedReader r = reader;
        if (r == null) {
            r = new BufferedReader(new InputStreamReader(body, getCharset()));
            reader = r;
        }
        return r;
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
