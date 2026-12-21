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
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventFilter;
import org.openhab.io.neeo.internal.servletservices.ServletService;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests that {@link AbstractServlet#doPost} logs the post body at DEBUG and still hands the full body to the service,
 * and passes the original request to the service when DEBUG is off.
 *
 * @author Mark Herwege - Initial contribution
 */
@NonNullByDefault
public class AbstractServletTest {

    private static final String BODY = "{\"uid\":\"lghorizon:box:settopbox\"}";

    /** Handles the "neeostatus" route, reading post bodies via the reader or the input stream */
    private static class TestService implements ServletService {
        @Nullable
        String body;
        @Nullable
        HttpServletRequest request;
        boolean useStream;

        @Override
        public boolean canHandleRoute(String[] paths) {
            return "neeostatus".equals(paths[0]);
        }

        @Override
        public void handleGet(HttpServletRequest req, String[] paths, HttpServletResponse resp) {
        }

        @Override
        public void handlePost(HttpServletRequest req, String[] paths, HttpServletResponse resp) throws IOException {
            request = req;
            if (useStream) {
                body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            } else {
                body = req.getReader().lines().collect(Collectors.joining("\n"));
            }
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
    private final Logger servletLogger = (Logger) LoggerFactory.getLogger(AbstractServlet.class);

    private static HttpServletRequest request(String pathInfo, String body) throws IOException {
        return TestRequests.request(pathInfo, body.getBytes(StandardCharsets.UTF_8), null);
    }

    @BeforeEach
    public void enableDebug() {
        // the regression only shows with DEBUG logging
        servletLogger.setLevel(Level.DEBUG);
    }

    @AfterEach
    public void resetLevel() {
        servletLogger.setLevel(null);
    }

    @Test
    public void bodyIsReadableViaReaderAfterLogging() throws IOException, ServletException {
        servlet.doPost(request("/neeostatus/updatedevice", BODY), mock(HttpServletResponse.class));

        assertEquals(BODY, service.body);
    }

    @Test
    public void bodyIsReadableViaStreamAfterLogging() throws IOException, ServletException {
        service.useStream = true;

        servlet.doPost(request("/neeostatus/updatedevice", BODY), mock(HttpServletResponse.class));

        assertEquals(BODY, service.body);
    }

    @Test
    public void bodyLargerThanLogLimitIsReadableInFull() throws IOException, ServletException {
        final String body = "x".repeat(AbstractServlet.MAX_LOGGED_BODY_BYTES + 100);

        servlet.doPost(request("/neeostatus/updatedevice", body), mock(HttpServletResponse.class));

        assertEquals(body, service.body);
    }

    @Test
    public void originalRequestIsPassedWhenDebugIsOff() throws IOException, ServletException {
        servletLogger.setLevel(Level.INFO);
        final HttpServletRequest req = request("/neeostatus/updatedevice", BODY);

        servlet.doPost(req, mock(HttpServletResponse.class));

        assertSame(req, service.request);
        assertEquals(BODY, service.body);
    }

    @Test
    public void unknownRouteDoesNotReadBody() throws IOException, ServletException {
        final HttpServletRequest req = request("/unknown/route", BODY);

        servlet.doPost(req, mock(HttpServletResponse.class));

        verify(req, never()).getInputStream();
        verify(req, never()).getReader();
    }
}
