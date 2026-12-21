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
 * Tests {@link CachedBodyRequest}
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class CachedBodyRequestTest {

    private static final String BODY = "{\"name\":\"Décodeur\"}";

    @Test
    public void bodyCanBeReadRepeatedlyViaReaderAndStream() throws IOException {
        final HttpServletRequest req = TestRequests.request("/neeostatus/updatedevice",
                BODY.getBytes(StandardCharsets.UTF_8), null);

        final CachedBodyRequest cached = new CachedBodyRequest(req);

        assertEquals(BODY, cached.getBody());
        assertEquals(BODY, cached.getReader().lines().collect(Collectors.joining("\n")));
        assertEquals(BODY, new String(cached.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertEquals(BODY, cached.getReader().lines().collect(Collectors.joining("\n")));
        verify(req, times(1)).getInputStream();
        verify(req, never()).getReader();
    }

    @Test
    public void requestCharsetIsUsed() throws IOException {
        final CachedBodyRequest cached = new CachedBodyRequest(TestRequests.request("/x",
                BODY.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1.name()));

        assertEquals(BODY, cached.getBody());
    }

    @Test
    public void invalidCharsetFallsBackToUtf8() throws IOException {
        final CachedBodyRequest cached = new CachedBodyRequest(
                TestRequests.request("/x", BODY.getBytes(StandardCharsets.UTF_8), "no-such-charset"));

        assertEquals(BODY, cached.getBody());
    }

    @Test
    public void emptyBody() throws IOException {
        final CachedBodyRequest cached = new CachedBodyRequest(TestRequests.request("/x", new byte[0], null));

        assertEquals("", cached.getBody());
        assertTrue(cached.getInputStream().isFinished());
        assertEquals(-1, cached.getInputStream().read());
    }
}
