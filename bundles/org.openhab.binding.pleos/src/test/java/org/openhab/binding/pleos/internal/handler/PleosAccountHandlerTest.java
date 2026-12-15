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
package org.openhab.binding.pleos.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.pleos.internal.api.PleosApiClient;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests for {@link PleosAccountHandler}.
 *
 * @author Stephan Sandmann - Initial contribution
 */
@NonNullByDefault
public class PleosAccountHandlerTest {

    private static final ZoneId TEST_ZONE = ZoneId.of("Europe/Berlin");

    @Test
    public void testCalculateSecretExpiryValidDate() {
        ZonedDateTime expiry = PleosAccountHandler.calculateSecretExpiry("2026-01-01", TEST_ZONE);
        assertNotNull(expiry);

        ZonedDateTime expected = LocalDate.of(2026, 1, 1).atStartOfDay(TEST_ZONE).plusDays(90);
        assertEquals(expected, expiry);
    }

    @Test
    public void testCalculateSecretExpiryInvalidDate() {
        assertNull(PleosAccountHandler.calculateSecretExpiry("invalid-date", TEST_ZONE));
        assertNull(PleosAccountHandler.calculateSecretExpiry("2026/01/01", TEST_ZONE));
    }

    @Test
    public void testCalculateSecretExpiryNullOrBlank() {
        assertNull(PleosAccountHandler.calculateSecretExpiry(null, TEST_ZONE));
        assertNull(PleosAccountHandler.calculateSecretExpiry("", TEST_ZONE));
        assertNull(PleosAccountHandler.calculateSecretExpiry("   ", TEST_ZONE));
    }

    @Test
    public void testRunIfCurrentClientSerializesPublicationWithClientReplacement() throws Exception {
        PleosAccountHandler handler = createInitializedAccountHandler();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            PleosApiClient initialClient = handler.getApiClient();
            assertNotNull(initialClient);

            CountDownLatch actionEntered = new CountDownLatch(1);
            CountDownLatch releaseAction = new CountDownLatch(1);
            AtomicBoolean replacementFinished = new AtomicBoolean(false);

            Future<Boolean> publishFuture = executor.submit(() -> handler.runIfCurrentClient(initialClient, () -> {
                actionEntered.countDown();
                try {
                    assertTrue(releaseAction.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                assertFalse(replacementFinished.get());
            }));

            assertTrue(actionEntered.await(5, TimeUnit.SECONDS));

            Thread reconfigThread = new Thread(() -> {
                handler.initialize();
                replacementFinished.set(true);
            });
            reconfigThread.start();

            // Give reconfigThread time to contend on the handler's monitor while action is still running
            Thread.sleep(100);
            assertFalse(replacementFinished.get());

            releaseAction.countDown();
            assertTrue(publishFuture.get(5, TimeUnit.SECONDS));
            reconfigThread.join(5000);
            assertTrue(replacementFinished.get());

            AtomicBoolean staleRan = new AtomicBoolean(false);
            assertFalse(handler.runIfCurrentClient(initialClient, () -> staleRan.set(true)));
            assertFalse(staleRan.get());
        } finally {
            executor.shutdownNow();
            handler.dispose();
        }
    }

    @Test
    public void testRunIfCurrentClientSkipsActionAfterDispose() throws Exception {
        PleosAccountHandler handler = createInitializedAccountHandler();
        try {
            PleosApiClient initialClient = handler.getApiClient();
            assertNotNull(initialClient);

            handler.dispose();

            AtomicBoolean ran = new AtomicBoolean(false);
            assertFalse(handler.runIfCurrentClient(initialClient, () -> ran.set(true)));
            assertFalse(ran.get());
        } finally {
            handler.dispose();
        }
    }

    private PleosAccountHandler createInitializedAccountHandler() throws Exception {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("pleos", "account", "testaccount"));
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("clientId", "id", "clientSecret", "secret", "brand", "HYUNDAI")));

        HttpClient httpClient = mock(HttpClient.class);
        Request request = mock(Request.class);
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(HttpStatus.OK_200);
        when(response.getContentAsString()).thenReturn("{\"data\":{\"accessToken\":\"token\",\"expiresIn\":3600}}");
        when(request.method(any(HttpMethod.class))).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        when(request.headers(any())).thenReturn(request);
        when(request.body(any())).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(httpClient.newRequest(anyString())).thenReturn(request);

        TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
        when(timeZoneProvider.getTimeZone()).thenReturn(TEST_ZONE);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        PleosAccountHandler handler = new PleosAccountHandler(bridge, httpClient, timeZoneProvider);
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }
}
