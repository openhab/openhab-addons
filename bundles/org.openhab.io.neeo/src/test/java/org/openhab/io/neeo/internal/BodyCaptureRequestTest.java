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
        return TestRequests.request("/neeostatus/updatedevice", body.getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8.name());
    }

    private static String readAll(HttpServletRequest req) throws IOException {
        return req.getReader().lines().collect(Collectors.joining("\n"));
    }

    @Test
    public void readerIsCaptured() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(BODY), 100);

        assertEquals(BODY, readAll(capture));
        assertEquals(BODY, capture.getCapturedBody());
    }

    @Test
    public void streamIsCaptured() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(BODY), 100);

        assertEquals(BODY, new String(capture.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertEquals(BODY, capture.getCapturedBody());
    }

    @Test
    public void readerKeepsOriginalDecodingWithoutCharset() throws IOException {
        // without character encoding, the original reader decodes as ISO-8859-1: the wrapper must not change that
        final byte[] body = BODY.getBytes(StandardCharsets.UTF_8);
        final String original = readAll(TestRequests.request("/x", body, null));

        final BodyCaptureRequest capture = new BodyCaptureRequest(TestRequests.request("/x", body, null), 100);

        assertEquals(new String(body, StandardCharsets.ISO_8859_1), original);
        assertEquals(original, readAll(capture));
        assertEquals(original, capture.getCapturedBody());
    }

    @Test
    public void streamWithoutCharsetIsLoggedAsUtf8() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(
                TestRequests.request("/x", BODY.getBytes(StandardCharsets.UTF_8), null), 100);

        capture.getInputStream().readAllBytes();

        assertEquals(BODY, capture.getCapturedBody());
    }

    @Test
    public void captureIsBoundedButFullBodyIsRead() throws IOException {
        final String body = "x".repeat(50) + BODY;

        final BodyCaptureRequest viaReader = new BodyCaptureRequest(request(body), 10);
        assertEquals(body, readAll(viaReader));
        assertEquals("x".repeat(10) + "...", viaReader.getCapturedBody());

        final BodyCaptureRequest viaStream = new BodyCaptureRequest(request(body), 10);
        assertEquals(body, new String(viaStream.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertEquals("x".repeat(10) + "...", viaStream.getCapturedBody());
    }

    @Test
    public void bodyOfExactlyMaxIsNotTruncated() throws IOException {
        final BodyCaptureRequest viaReader = new BodyCaptureRequest(request("0123456789"), 10);
        readAll(viaReader);
        assertEquals("0123456789", viaReader.getCapturedBody());

        final BodyCaptureRequest viaStream = new BodyCaptureRequest(request("0123456789"), 10);
        viaStream.getInputStream().readAllBytes();
        assertEquals("0123456789", viaStream.getCapturedBody());
    }

    @Test
    public void unreadBodyIsReportedAsNotRead() throws IOException {
        assertEquals("<not read>", new BodyCaptureRequest(request(BODY), 100).getCapturedBody());
    }

    @Test
    public void emptyBody() throws IOException {
        final BodyCaptureRequest capture = new BodyCaptureRequest(request(""), 100);

        assertEquals(-1, capture.getInputStream().read());
        assertEquals("", capture.getCapturedBody());
    }

    @Test
    public void originalRequestStillRejectsSwitchingAccessor() throws IOException {
        final BodyCaptureRequest readerFirst = new BodyCaptureRequest(request(BODY), 100);
        assertSame(readerFirst.getReader(), readerFirst.getReader());
        assertThrows(IllegalStateException.class, readerFirst::getInputStream);

        final BodyCaptureRequest streamFirst = new BodyCaptureRequest(request(BODY), 100);
        assertSame(streamFirst.getInputStream(), streamFirst.getInputStream());
        assertThrows(IllegalStateException.class, streamFirst::getReader);
    }
}
