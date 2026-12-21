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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Tests {@link BodyCaptureRequest}
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class BodyCaptureRequestTest {

    private static final String BODY = "{\"name\":\"Décodeur\"}";

    private static HttpServletRequest request(String body) throws IOException {
        return TestRequests.request("/neeostatus/updatedevice", body.getBytes(StandardCharsets.UTF_8), null);
    }

    @Test
    public void fullBodyIsCapturedAndReadableViaReader() throws IOException {
        final HttpServletRequest req = request(BODY);
        final BodyCaptureRequest capture = new BodyCaptureRequest(req, 100);

        assertEquals(BODY, capture.getCapturedBody());
        assertEquals(BODY, capture.getReader().lines().collect(Collectors.joining("\n")));
        verify(req, never()).getReader();
    }

    @Test
    public void fullBodyIsReadableViaStream() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(BODY), 100);

        assertEquals(BODY, new String(capture.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertTrue(capture.getInputStream().isFinished());
    }

    @Test
    public void captureIsBoundedButFullBodyStaysReadable() throws IOException {
        final String body = "x".repeat(50) + BODY;
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(body), 10);

        assertEquals("x".repeat(10) + "...", capture.getCapturedBody());
        assertEquals(body, capture.getReader().lines().collect(Collectors.joining("\n")));
    }

    @Test
    public void bodyOfExactlyMaxIsNotTruncated() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request("0123456789"), 10);

        assertEquals("0123456789", capture.getCapturedBody());
    }

    @Test
    public void switchingAccessorIsRejected() throws IOException {
        final BodyCaptureRequest readerFirst = new BodyCaptureRequest(request(BODY), 100);
        assertSame(readerFirst.getReader(), readerFirst.getReader());
        assertThrows(IllegalStateException.class, readerFirst::getInputStream);

        final BodyCaptureRequest streamFirst = new BodyCaptureRequest(request(BODY), 100);
        assertSame(streamFirst.getInputStream(), streamFirst.getInputStream());
        assertThrows(IllegalStateException.class, streamFirst::getReader);
    }

    @Test
    public void requestCharsetIsUsed() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(TestRequests.request("/x",
                BODY.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1.name()), 100);

        assertEquals(BODY, capture.getCapturedBody());
        assertEquals(BODY, capture.getReader().readLine());
    }

    @Test
    public void emptyBody() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(""), 100);

        assertEquals("", capture.getCapturedBody());
        assertEquals(-1, capture.getInputStream().read());
        assertTrue(capture.getInputStream().isFinished());
    }
}
