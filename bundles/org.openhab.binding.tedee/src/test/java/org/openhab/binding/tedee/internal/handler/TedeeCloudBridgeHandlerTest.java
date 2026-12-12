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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.configuration.TedeeCloudConfiguration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;

/**
 * Tests the connectivity separation between Tedee Cloud locks and keypads.
 *
 * @author Alexander Goll - Keypad isolation coverage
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
            verify(client).newRequest(KEYPADS_URL);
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
            assertTrue(newLockRequestStarted.await(5, TimeUnit.SECONDS));

            releaseOldKeypadRequest.countDown();
            assertTrue(oldKeypadRequestFinished.await(5, TimeUnit.SECONDS));
            verify(replacementHandler, never()).updateKeypadData(any(), anyString());

            releaseNewLockRequest.countDown();
        } finally {
            releaseOldKeypadRequest.countDown();
            releaseNewLockRequest.countDown();
            handler.dispose();
        }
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
