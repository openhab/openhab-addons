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
package org.openhab.binding.tibber.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.tibber.internal.TibberBindingConstants.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tibber.internal.handler.TibberHandler;
import org.openhab.binding.tibber.internal.history.TibberHistory.HistoryRequest;
import org.openhab.binding.tibber.internal.history.TibberHistory.TimeWindow;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.scheduler.CronScheduler;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.internal.ThingImpl;
import org.osgi.framework.BundleContext;

/**
 * The {@link TibberHandlerTest} checks handler initialization
 *
 * @author Bernd Weymann - Initial contribution
 * @author Bernd Weymann - Add history channel group
 * @author Leo Siepel - Verify concurrent price and history status updates
 */
@NonNullByDefault
public class TibberHandlerTest {

    static String readResponse(String fileName) {
        try {
            return new String(Files.readAllBytes(Paths.get(fileName)));
        } catch (IOException e) {
            fail("Error reading file " + fileName);
        }
        return "";
    }

    static Map<String, Object> createInitialResponse(String responseFileName) {
        ContentResponse responseMock = mock(ContentResponse.class);
        when(responseMock.getStatus()).thenReturn(HttpStatus.OK_200);
        when(responseMock.getContentAsString()).thenReturn(readResponse(responseFileName),
                readResponse("src/test/resources/price-query-response.json"));
        Request requestMock = mock(Request.class);
        when(requestMock.timeout(anyLong(), any())).thenReturn(requestMock);
        when(requestMock.headers(any())).thenReturn(requestMock);
        try {
            when(requestMock.send()).thenReturn(responseMock);
        } catch (InterruptedException | TimeoutException | ExecutionException e) {
            fail(e.getMessage());
        }
        HttpClient httpClientMock = mock(HttpClient.class);
        when(httpClientMock.POST(anyString())).thenReturn(requestMock);
        ThingImpl thing = new ThingImpl(TIBBER_THING_TYPE, "test");
        Configuration config = new Configuration();
        config.put("token", "testToken");
        config.put("homeid", "testHomeId");
        thing.setConfiguration(config);

        TibberHandlerMock handler = new TibberHandlerMock(thing, httpClientMock, mock(CronScheduler.class),
                mock(BundleContext.class), () -> ZoneOffset.UTC, mock(StorageService.class));
        TibberHandlerCallbackMock callback = spy(new TibberHandlerCallbackMock());
        handler.setCallback(callback);
        Map<String, Object> initialResponse = new HashMap<>();
        initialResponse.put(TibberHandler.class.getCanonicalName(), handler);
        initialResponse.put(TibberHandlerCallbackMock.class.getCanonicalName(), callback);
        return initialResponse;
    }

    @Test
    void testNonCustomer() {
        Map<String, Object> mocks = createInitialResponse("src/test/resources/subscription-null-response.json");
        TibberHandler handler = (TibberHandler) mocks.get(TibberHandler.class.getCanonicalName());
        TibberHandlerCallbackMock callback = (TibberHandlerCallbackMock) mocks
                .get(TibberHandlerCallbackMock.class.getCanonicalName());
        assertNotNull(handler);
        assertNotNull(callback);
        handler.initialize();
        callback.waitFor(ThingStatus.ONLINE);
        handler.dispose();
    }

    @Test
    void testValidCustomer() {
        Map<String, Object> mocks = createInitialResponse("src/test/resources/subscription-currency-response.json");
        TibberHandler handler = (TibberHandler) mocks.get(TibberHandler.class.getCanonicalName());
        TibberHandlerCallbackMock callback = (TibberHandlerCallbackMock) mocks
                .get(TibberHandlerCallbackMock.class.getCanonicalName());
        assertNotNull(handler);
        assertNotNull(callback);
        try {
            handler.initialize();
            verify(callback, timeout(10_000).times(2)).statusUpdated(any(),
                    argThat(status -> status.getStatus() == ThingStatus.ONLINE));
            ChannelUID averagePrices = new ChannelUID(handler.getThing().getUID(), CHANNEL_GROUP_PRICE,
                    CHANNEL_AVERAGE);
            verify(callback).sendTimeSeries(eq(averagePrices), argThat(series -> series.size() > 0));
        } finally {
            handler.dispose();
        }
    }

    @Test
    void successfulPriceUpdatePreservesHistoryProgress() throws Exception {
        Map<String, Object> mocks = createInitialResponse("src/test/resources/subscription-currency-response.json");
        TibberHandler handler = (TibberHandler) mocks.get(TibberHandler.class.getCanonicalName());
        TibberHandlerCallbackMock callback = (TibberHandlerCallbackMock) mocks
                .get(TibberHandlerCallbackMock.class.getCanonicalName());
        assertNotNull(handler);
        assertNotNull(callback);

        Request request = handler.getRequest();
        ContentResponse response = request.send();
        AtomicBoolean initializing = new AtomicBoolean(true);
        CountDownLatch priceRequested = new CountDownLatch(1);
        CountDownLatch releasePrice = new CountDownLatch(1);
        when(request.send()).thenAnswer(invocation -> {
            if (!initializing.getAndSet(false)) {
                priceRequested.countDown();
                assertTrue(releasePrice.await(5, TimeUnit.SECONDS));
            }
            return response;
        });

        try {
            handler.initialize();
            assertTrue(priceRequested.await(5, TimeUnit.SECONDS));
            handler.historyUpdated(new HistoryRequest(TimeWindow.MONTHLY, false), null);
            releasePrice.countDown();

            verify(callback, timeout(5000).times(2)).statusUpdated(any(),
                    argThat(status -> status.getStatus() == ThingStatus.ONLINE
                            && "@text/status.history-update [\"MONTHLY\"]".equals(status.getDescription())));
        } finally {
            releasePrice.countDown();
            handler.dispose();
        }
    }

    @Test
    void testError() {
        Map<String, Object> mocks = createInitialResponse("src/test/resources/subscription-error-response.json");
        TibberHandler handler = (TibberHandler) mocks.get(TibberHandler.class.getCanonicalName());
        TibberHandlerCallbackMock callback = (TibberHandlerCallbackMock) mocks
                .get(TibberHandlerCallbackMock.class.getCanonicalName());
        assertNotNull(handler);
        assertNotNull(callback);
        handler.initialize();
        callback.waitFor(ThingStatus.OFFLINE);
        handler.dispose();
    }
}
