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

package org.openhab.binding.tedee.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openhab.binding.tedee.internal.configuration.TedeeCloudConfiguration;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;

/**
 * Tests the connectivity separation between Tedee Cloud locks and keypads.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
class TedeeCloudBridgeHandlerTest {

    private static final String LOCKS_URL = "https://api.tedee.com/api/v37/my/lock/?ItemsPerPage=100&Page=1";
    private static final String KEYPADS_URL = "https://api.tedee.com/api/v37/my/keypad";

    @Test
    void shouldNotRequestKeypadsWithoutRegisteredHandler() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(locksResponse);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        try {
            handler.initialize();

            assertTrue(handler.online.await(5, TimeUnit.SECONDS));
            handler.refreshDevices();
            verify(client).newRequest(LOCKS_URL);
            verify(client, never()).newRequest(KEYPADS_URL);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldRemainOnlineWhenKeypadRequestFails() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.FORBIDDEN_403, "");
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(locksResponse, keypadsResponse);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, mock(TedeeKeypadHandler.class));
        try {
            handler.initialize();

            assertTrue(handler.online.await(5, TimeUnit.SECONDS));
            verify(client).newRequest(LOCKS_URL);
            // The keypad request is only sent after the bridge has gone online.
            verify(client, timeout(5000)).newRequest(KEYPADS_URL);
            assertTrue(handler.lastStatus == ThingStatus.ONLINE);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldIgnoreKeypadResponseFromPreviousApiSession() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":456,\"name\":\"Keypad\",\"isConnected\":true," + "\"connectedToLockId\":123}]}");
        ContentResponse newKeypadsResponse = response(HttpStatus.FORBIDDEN_403, "");
        CountDownLatch oldKeypadRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseOldKeypadRequest = new CountDownLatch(1);
        CountDownLatch oldKeypadRequestFinished = new CountDownLatch(1);
        CountDownLatch newLockRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseNewLockRequest = new CountDownLatch(1);
        AtomicInteger requestCount = new AtomicInteger();

        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenAnswer(invocation -> {
            return switch (requestCount.incrementAndGet()) {
                case 1 -> locksResponse;
                case 2 -> {
                    oldKeypadRequestStarted.countDown();
                    try {
                        releaseOldKeypadRequest.await(5, TimeUnit.SECONDS);
                    } finally {
                        oldKeypadRequestFinished.countDown();
                    }
                    yield keypadsResponse;
                }
                case 3 -> {
                    newLockRequestStarted.countDown();
                    releaseNewLockRequest.await(5, TimeUnit.SECONDS);
                    yield locksResponse;
                }
                case 4 -> newKeypadsResponse;
                default -> throw new IllegalStateException("Unexpected Tedee Cloud request");
            };
        });

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, mock(TedeeKeypadHandler.class));
        try {
            handler.initialize();
            assertTrue(oldKeypadRequestStarted.await(5, TimeUnit.SECONDS));

            handler.dispose();
            handler.initialize();
            TedeeKeypadHandler replacementHandler = mock(TedeeKeypadHandler.class);
            handler.registerKeypadHandler(456, replacementHandler);

            // Refreshes are serialized, so the new session's refresh starts once the old one has finished.
            releaseOldKeypadRequest.countDown();
            assertTrue(oldKeypadRequestFinished.await(5, TimeUnit.SECONDS));
            assertTrue(newLockRequestStarted.await(5, TimeUnit.SECONDS));
            verify(replacementHandler, never()).updateKeypadData(any(), any());

            releaseNewLockRequest.countDown();
        } finally {
            releaseOldKeypadRequest.countDown();
            releaseNewLockRequest.countDown();
            handler.dispose();
        }
    }

    @Test
    void shouldMarkRegisteredKeypadMissingFromResponseAsGone() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        TedeeKeypadHandler presentKeypad = mock(TedeeKeypadHandler.class);
        TedeeKeypadHandler missingKeypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, presentKeypad);
        handler.registerKeypadHandler(789, missingKeypad);
        try {
            handler.initialize();

            verify(presentKeypad, timeout(5000)).updateKeypadData(any(), any());
            verify(missingKeypad, timeout(5000)).updateKeypadMissing(789);
            verify(presentKeypad, never()).updateKeypadMissing(anyInt());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldIgnoreKeypadResponseAfterKeypadWasReconfigured() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200, "{\"result\":[]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        CountDownLatch keypadRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseKeypadRequest = new CountDownLatch(1);
        AtomicInteger requestCount = new AtomicInteger();

        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenAnswer(invocation -> {
            if (requestCount.incrementAndGet() % 2 == 1) {
                return locksResponse;
            }
            keypadRequestStarted.countDown();
            releaseKeypadRequest.await(5, TimeUnit.SECONDS);
            return keypadsResponse;
        });

        TestableTedeeCloudBridgeHandler handler = handler(client);
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);
        TedeeKeypadHandler missingKeypad = mock(TedeeKeypadHandler.class);
        handler.registerKeypadHandler(456, keypad);
        handler.registerKeypadHandler(789, missingKeypad);
        try {
            handler.initialize();
            assertTrue(keypadRequestStarted.await(5, TimeUnit.SECONDS));

            // Both Things are reconfigured to other keypads while the response for the old ones is pending.
            handler.unregisterKeypadHandler(456, keypad);
            handler.registerKeypadHandler(111, keypad);
            handler.unregisterKeypadHandler(789, missingKeypad);
            handler.registerKeypadHandler(222, missingKeypad);
            releaseKeypadRequest.countDown();

            verify(keypad, after(1000).never()).updateKeypadData(any(), any());
            verify(keypad, never()).updateKeypadMissing(anyInt());
            verify(missingKeypad, never()).updateKeypadMissing(anyInt());
            verify(missingKeypad, never()).updateKeypadData(any(), any());
        } finally {
            releaseKeypadRequest.countDown();
            handler.dispose();
        }
    }

    @Test
    void shouldMergeRefreshRequestsArrivingInQuickSuccession() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, keypad);
        try {
            handler.initialize();
            verify(keypad, timeout(5000)).updateKeypadData(any(), any());

            handler.refreshDevices();
            handler.refreshDevices();
            handler.refreshDevices();

            // One update from the initial check and one from the merged refresh; the bounded wait lets any
            // additional refresh run so that it would be counted.
            verify(keypad, timeout(5000).times(2)).updateKeypadData(any(), any());
            verify(keypad, after(2000).times(2)).updateKeypadData(any(), any());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldRefreshKeypadsWithoutRequestingLocksAgain() throws Exception {
        HttpClient client = clientReturning(
                "{\"result\":[{\"id\":456,\"isConnected\":true,\"connectedToLockId\":123}]}");
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, keypad);
        try {
            handler.initialize();
            verify(keypad, timeout(5000)).updateKeypadData(any(), eq("Front door"));

            handler.refreshDevices();

            verify(keypad, timeout(5000).times(2)).updateKeypadData(any(), eq("Front door"));
            verify(client, times(2)).newRequest(KEYPADS_URL);
            verify(client, times(1)).newRequest(LOCKS_URL);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldNotRefreshKeypadsAfterFailedBridgeCheck() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse tooManyRequests = tooManyRequests(null);
        when(client.newRequest(anyString())).thenReturn(request);
        when(request.send()).thenReturn(tooManyRequests);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, mock(TedeeKeypadHandler.class));
        try {
            handler.initialize();
            verify(client, timeout(5000)).newRequest(LOCKS_URL);

            handler.refreshDevices();

            // The queued refresh is due after 500 ms.
            verify(client, after(2000).never()).newRequest(KEYPADS_URL);
            verify(client, times(1)).newRequest(LOCKS_URL);
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldKeepPollingInitializedKeypadsAfterBridgeReinitialization() throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);
        when(keypad.getKeypadId()).thenReturn(456);
        Thing keypadThing = mock(Thing.class);
        when(keypadThing.getHandler()).thenReturn(keypad);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getThings()).thenReturn(List.of(keypadThing));

        TestableTedeeCloudBridgeHandler handler = new TestableTedeeCloudBridgeHandler(bridge, client);
        try {
            handler.initialize();
            verify(keypad, timeout(5000)).updateKeypadData(any(), any());

            // A configuration change disposes and initializes the bridge handler, but not its children.
            handler.dispose();
            handler.initialize();

            verify(keypad, timeout(5000).times(2)).updateKeypadData(any(), any());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void shouldNotStartRefreshWhileAnotherIsInFlight() throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request locksRequest = mock(Request.class, RETURNS_SELF);
        Request keypadsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        CountDownLatch firstKeypadRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstKeypadRequest = new CountDownLatch(1);
        AtomicInteger keypadRequestCount = new AtomicInteger();
        when(client.newRequest(LOCKS_URL)).thenReturn(locksRequest);
        when(client.newRequest(KEYPADS_URL)).thenReturn(keypadsRequest);
        when(locksRequest.send()).thenReturn(locksResponse);
        when(keypadsRequest.send()).thenAnswer(invocation -> {
            if (keypadRequestCount.incrementAndGet() == 1) {
                firstKeypadRequestStarted.countDown();
                releaseFirstKeypadRequest.await(10, TimeUnit.SECONDS);
            }
            return keypadsResponse;
        });
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);

        TestableTedeeCloudBridgeHandler handler = handler(client);
        handler.registerKeypadHandler(456, keypad);
        try {
            handler.initialize();
            assertTrue(firstKeypadRequestStarted.await(5, TimeUnit.SECONDS));

            handler.refreshDevices();
            handler.refreshDevices();

            // The queued refresh is due after 500 ms; it must wait for the refresh in flight.
            verify(client, after(2000).times(1)).newRequest(KEYPADS_URL);

            releaseFirstKeypadRequest.countDown();

            verify(keypad, timeout(5000).times(2)).updateKeypadData(any(), any());
            verify(client, after(1000).times(2)).newRequest(KEYPADS_URL);
            verify(client, times(1)).newRequest(LOCKS_URL);
        } finally {
            releaseFirstKeypadRequest.countDown();
            handler.dispose();
        }
    }

    @Test
    void shouldRetryFailedBridgeCheckEarlierAndThenRefreshKeypads() throws Exception {
        TedeeKeypadHandler keypad = mock(TedeeKeypadHandler.class);
        ManualScheduler scheduler = new ManualScheduler();
        TestableTedeeCloudBridgeHandler handler = handler(
                clientReturningLocks(response(HttpStatus.INTERNAL_SERVER_ERROR_500, ""),
                        response(HttpStatus.OK_200, "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}")),
                scheduler);
        handler.registerKeypadHandler(456, keypad);

        handler.initialize();
        assertEquals(120, scheduler.runNextAndGetDelay());
        verify(keypad, never()).updateKeypadData(any(), any());

        assertEquals(300, scheduler.runNextAndGetDelay());
        assertEquals(ThingStatus.ONLINE, handler.lastStatus);
        verify(keypad).updateKeypadData(any(), any());
    }

    @Test
    void shouldNotRetryLaterThanTheNextRegularCheck() throws Exception {
        assertEquals(60, delayAfterFailedCheck(response(HttpStatus.INTERNAL_SERVER_ERROR_500, ""), 60));
    }

    @Test
    void shouldNotRetryEarlierWhenAccessIsDenied() throws Exception {
        assertEquals(300, delayAfterFailedCheck(response(HttpStatus.UNAUTHORIZED_401, ""), 300));
        assertEquals(300, delayAfterFailedCheck(response(HttpStatus.FORBIDDEN_403, ""), 300));
    }

    @Test
    void shouldWaitAsLongAsRequestedWhenRateLimitIsExceeded() throws Exception {
        assertEquals(400, delayAfterFailedCheck(tooManyRequests("400"), 300));
        assertEquals(120, delayAfterFailedCheck(tooManyRequests("5"), 300));
        assertEquals(3600, delayAfterFailedCheck(tooManyRequests("999999"), 300));
        assertEquals(120, delayAfterFailedCheck(tooManyRequests("soon"), 300));
        assertEquals(120, delayAfterFailedCheck(tooManyRequests(null), 300));
    }

    @Test
    void shouldNotScheduleAnotherCheckAfterDispose() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        HttpClient client = mock(HttpClient.class);
        Request request = mock(Request.class, RETURNS_SELF);
        ContentResponse failure = response(HttpStatus.INTERNAL_SERVER_ERROR_500, "");
        when(client.newRequest(anyString())).thenReturn(request);
        TestableTedeeCloudBridgeHandler handler = handler(client, scheduler);
        when(request.send()).thenAnswer(invocation -> {
            handler.dispose();
            return failure;
        });

        handler.initialize();
        scheduler.runNext();

        assertTrue(scheduler.tasks.isEmpty());
    }

    @Test
    void shouldCancelPendingCheckOnDispose() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        TestableTedeeCloudBridgeHandler handler = handler(
                clientReturningLocks(response(HttpStatus.INTERNAL_SERVER_ERROR_500, "")), scheduler);
        handler.initialize();
        scheduler.runNext();

        handler.dispose();

        verify(scheduler.pendingCheck).cancel(true);
    }

    private static long delayAfterFailedCheck(ContentResponse failure, int pollInterval) throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        TestableTedeeCloudBridgeHandler handler = handler(clientReturningLocks(failure), scheduler);
        handler.configuration.pollInterval = pollInterval;
        handler.initialize();
        return scheduler.runNextAndGetDelay();
    }

    private static ContentResponse tooManyRequests(@Nullable String retryAfter) {
        ContentResponse response = response(HttpStatus.TOO_MANY_REQUESTS_429, "");
        HttpFields.Mutable headers = HttpFields.build();
        if (retryAfter != null) {
            headers.put(HttpHeader.RETRY_AFTER, retryAfter);
        }
        when(response.getHeaders()).thenReturn(headers);
        return response;
    }

    private static HttpClient clientReturningLocks(ContentResponse first, ContentResponse... next) throws Exception {
        HttpClient client = clientReturning("{\"result\":[{\"id\":456,\"isConnected\":true}]}");
        Request locksRequest = mock(Request.class, RETURNS_SELF);
        when(client.newRequest(LOCKS_URL)).thenReturn(locksRequest);
        when(locksRequest.send()).thenReturn(first, next);
        return client;
    }

    private static TestableTedeeCloudBridgeHandler handler(HttpClient client, ManualScheduler scheduler) {
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler.service);
            return handler(client);
        }
    }

    /**
     * Runs scheduled tasks only when a test asks for it, so that the tests do not have to wait for a delay.
     */
    private static final class ManualScheduler {
        private final ScheduledExecutorService service = mock(ScheduledExecutorService.class);
        private final ScheduledFuture<?> pendingCheck = mock(ScheduledFuture.class);
        private final List<Runnable> tasks = new ArrayList<>();
        private long lastDelay = -1;

        ManualScheduler() {
            doAnswer(invocation -> tasks.add(invocation.getArgument(0))).when(service).execute(any(Runnable.class));
            doAnswer(invocation -> {
                tasks.add(invocation.getArgument(0));
                lastDelay = invocation.getArgument(1);
                return pendingCheck;
            }).when(service).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.SECONDS));
        }

        void runNext() {
            tasks.removeFirst().run();
        }

        long runNextAndGetDelay() {
            runNext();
            assertEquals(1, tasks.size(), "Exactly one check must be pending");
            return lastDelay;
        }
    }

    private static HttpClient clientReturning(String keypadsContent) throws Exception {
        HttpClient client = mock(HttpClient.class);
        Request locksRequest = mock(Request.class, RETURNS_SELF);
        Request keypadsRequest = mock(Request.class, RETURNS_SELF);
        ContentResponse locksResponse = response(HttpStatus.OK_200,
                "{\"result\":[{\"id\":123,\"name\":\"Front door\"}]}");
        ContentResponse keypadsResponse = response(HttpStatus.OK_200, keypadsContent);
        when(client.newRequest(LOCKS_URL)).thenReturn(locksRequest);
        when(client.newRequest(KEYPADS_URL)).thenReturn(keypadsRequest);
        when(locksRequest.send()).thenReturn(locksResponse);
        when(keypadsRequest.send()).thenReturn(keypadsResponse);
        return client;
    }

    private static ContentResponse response(int status, String content) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(content);
        return response;
    }

    private static TestableTedeeCloudBridgeHandler handler(HttpClient client) {
        return new TestableTedeeCloudBridgeHandler(mock(Bridge.class), client);
    }

    private static final class TestableTedeeCloudBridgeHandler extends TedeeCloudBridgeHandler {
        private final TedeeCloudConfiguration configuration = new TedeeCloudConfiguration();
        private final CountDownLatch online = new CountDownLatch(1);
        private ThingStatus lastStatus = ThingStatus.UNKNOWN;

        TestableTedeeCloudBridgeHandler(Bridge bridge, HttpClient client) {
            super(bridge, client);
            configuration.personalAccessKey = "personal-key";
        }

        @Override
        protected <T> T getConfigAs(Class<T> configClass) {
            return configClass.cast(configuration);
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            lastStatus = status;
            if (status == ThingStatus.ONLINE) {
                online.countDown();
            }
        }
    }
}
