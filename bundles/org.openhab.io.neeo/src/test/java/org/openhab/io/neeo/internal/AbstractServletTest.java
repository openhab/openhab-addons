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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventFilter;
import org.openhab.io.neeo.internal.servletservices.ServletService;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests that {@link AbstractServlet#doPost} leaves the body readable for the service
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class AbstractServletTest {

    private static final String BODY = "{\"uid\":\"lghorizon:box:settopbox\"}";

    /** Handles the "neeostatus" route, reading post bodies via the reader like ThingDashboardService */
    private static class TestService implements ServletService {
        @Nullable
        String body;

        @Override
        public boolean canHandleRoute(String[] paths) {
            return "neeostatus".equals(paths[0]);
        }

        @Override
        public void handleGet(HttpServletRequest req, String[] paths, HttpServletResponse resp) {
        }

        @Override
        public void handlePost(HttpServletRequest req, String[] paths, HttpServletResponse resp) throws IOException {
            body = req.getReader().lines().collect(Collectors.joining("\n"));
        }

        @Override
        public boolean handleEvent(Event event) {
            return false;
        }

        @Override
        public @Nullable EventFilter getEventFilter() {
            return null;
        }

        @Override
        public void close() {
        }
    }

    private final TestService service = new TestService();
    private final AbstractServlet servlet = new AbstractServlet(mock(ServiceContext.class), "/neeo", service) {
        private static final long serialVersionUID = 1L;
    };

    private static HttpServletRequest request(@Nullable String pathInfo) throws IOException {
        return TestRequests.request(pathInfo, BODY.getBytes(StandardCharsets.UTF_8), null);
    }

    /**
     * The request refuses getReader() once the input stream was read (like Jetty), so the service only gets the body
     * if doPost hands it the cached request, whatever the log level.
     */
    @Test
    public void postBodyIsReadableByServiceAfterBeingReadForLogging() throws IOException, ServletException {
        final HttpServletResponse resp = mock(HttpServletResponse.class);

        servlet.doPost(request("/neeostatus/updatedevice"), resp);

        assertEquals(BODY, service.body);
        verify(resp, never()).sendError(anyInt());
    }
}
