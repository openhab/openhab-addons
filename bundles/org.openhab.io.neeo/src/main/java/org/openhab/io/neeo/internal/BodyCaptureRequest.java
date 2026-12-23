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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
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
 * A {@link HttpServletRequestWrapper} that captures the start of the request body (up to a maximum size) while the
 * handler reads it, so it can be logged afterwards.
 * <p>
 * The handler reads through the original request's {@link #getReader()} or {@link #getInputStream()}, so the body is
 * decoded exactly as without this wrapper, and the original request still allows only one of both. Nothing beyond the
 * captured part is buffered.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class BodyCaptureRequest extends HttpServletRequestWrapper {

    private final int maxCapture;

    /** Captured bytes, when the body is read through the input stream */
    private final ByteArrayOutputStream capturedBytes = new ByteArrayOutputStream();

    /** Captured characters, when the body is read through the reader */
    private final StringBuilder capturedChars = new StringBuilder();

    private boolean truncated;
    private boolean read;

    private @Nullable ServletInputStream inputStream;
    private @Nullable BufferedReader reader;

    /**
     * Creates the wrapper, nothing is read from the request yet
     *
     * @param request the request
     * @param maxCapture the maximum number of bytes (input stream) or characters (reader) to capture
     */
    public BodyCaptureRequest(HttpServletRequest request, int maxCapture) {
        super(request);
        this.maxCapture = maxCapture;
    }

    /**
     * Returns the captured start of the body, as far as it was read. Characters read through the reader are returned
     * as decoded by the original request. Bytes read through the input stream are decoded with the request character
     * encoding (UTF-8 if none), for logging only. A truncated capture ends with "...".
     *
     * @return the captured body, "<not read>" if the body wasn't read
     */
    public String getCapturedBody() {
        if (!read) {
            return "<not read>";
        }
        final String body = capturedChars.length() > 0 ? capturedChars.toString()
                : new String(capturedBytes.toByteArray(), getLogCharset());
        return truncated ? body + "..." : body;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        ServletInputStream in = inputStream;
        if (in == null) {
            in = new CapturingInputStream(super.getInputStream());
            inputStream = in;
            read = true;
        }
        return in;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        BufferedReader r = reader;
        if (r == null) {
            r = new BufferedReader(new CapturingReader(super.getReader()));
            reader = r;
            read = true;
        }
        return r;
    }

    private void capture(int b) {
        if (capturedBytes.size() < maxCapture) {
            capturedBytes.write(b);
        } else {
            truncated = true;
        }
    }

    private void capture(char[] chars, int off, int len) {
        final int room = maxCapture - capturedChars.length();
        if (len > room) {
            truncated = true;
        }
        if (room > 0) {
            capturedChars.append(chars, off, Math.min(len, room));
        }
    }

    private Charset getLogCharset() {
        final String encoding = getCharacterEncoding();
        if (encoding != null && !encoding.isBlank()) {
            try {
                return Charset.forName(encoding);
            } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                // fall through
            }
        }
        return StandardCharsets.UTF_8;
    }

    /** Passes reads through to the original input stream, capturing what is read */
    @NonNullByDefault({})
    private class CapturingInputStream extends ServletInputStream {
        private final ServletInputStream original;

        CapturingInputStream(ServletInputStream original) {
            this.original = original;
        }

        @Override
        public int read() throws IOException {
            final int b = original.read();
            if (b != -1) {
                capture(b);
            }
            return b;
        }

        @Override
        public boolean isFinished() {
            return original.isFinished();
        }

        @Override
        public boolean isReady() {
            return original.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            original.setReadListener(readListener);
        }
    }

    /** Passes reads through to the original reader, capturing what is read */
    @NonNullByDefault({})
    private class CapturingReader extends Reader {
        private final Reader original;

        CapturingReader(Reader original) {
            this.original = original;
        }

        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            final int n = original.read(cbuf, off, len);
            if (n > 0) {
                capture(cbuf, off, n);
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            original.close();
        }
    }
}
