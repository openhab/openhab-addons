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
package org.openhab.binding.gardena;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.WWWAuthenticationProtocolHandler;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.openhab.binding.gardena.internal.GardenaBindingConstants;
import org.openhab.binding.gardena.internal.handler.GardenaAccountHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ThingStatusInfoBuilder;

/**
 * Tests for the Gardena account handler.
 *
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
public class GardenaAccountHandlerTest {
    private static final long TIMEOUT_SECONDS = 20;

    private final Request request = mock(Request.class, Answers.RETURNS_SELF);
    private final HttpClient httpClient = mock(HttpClient.class, Answers.RETURNS_DEEP_STUBS);
    private final HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
    private final WebSocketFactory webSocketFactory = mock(WebSocketFactory.class);
    private final TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Bridge bridge = BridgeBuilder.create(GardenaBindingConstants.THING_TYPE_ACCOUNT, "test")
            .withConfiguration(new Configuration(Map.of("apiKey", "key", "apiSecret", "secret"))).build();
    private final BlockingQueue<ThingStatusInfo> statuses = new LinkedBlockingQueue<>();
    private GardenaAccountHandler handler = createHandler();

    @BeforeEach
    public void setUp() {
        when(httpClient.newRequest(anyString())).thenReturn(request);
        when(httpClientFactory.createHttpClient(anyString())).thenReturn(httpClient);
        when(webSocketFactory.createWebSocketClient(anyString())).thenReturn(mock(WebSocketClient.class));
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));
        doAnswer(invocation -> {
            ThingStatusInfo info = invocation.getArgument(1);
            bridge.setStatusInfo(info);
            statuses.add(info);
            return null;
        }).when(callback).statusUpdated(eq(bridge), any(ThingStatusInfo.class));
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    @Test
    public void rejectedCredentialsAreReportedAsConfigurationError() throws Exception {
        ContentResponse rejected = response(HttpStatus.UNAUTHORIZED_401, "");
        when(request.send()).thenReturn(rejected);

        handler.initialize();

        ThingStatusInfo info = awaitStatus();
        assertEquals(ThingStatus.OFFLINE, info.getStatus());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, info.getStatusDetail());
        verify(httpClient.getProtocolHandlers()).remove(WWWAuthenticationProtocolHandler.NAME);
    }

    @Test
    public void timeoutOnlyUpdateKeepsRateLimitBackoff() throws Exception {
        ContentResponse rateLimit = response(HttpStatus.TOO_MANY_REQUESTS_429, "");
        when(request.send()).thenReturn(rateLimit);
        handler.initialize();
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, awaitStatus().getStatusDetail());
        String retryDeadline = bridge.getProperties().get(GardenaBindingConstants.API_CALL_SUPPRESSION_UNTIL);
        assertNotNull(retryDeadline);

        handler.handleConfigurationUpdate(Map.of("connectionTimeout", 25));

        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, awaitStatus().getStatusDetail());
        assertEquals(retryDeadline, bridge.getProperties().get(GardenaBindingConstants.API_CALL_SUPPRESSION_UNTIL));
        verify(request).send();
    }

    @Test
    public void correctedCredentialsConnectWhenPreviousAttemptFailsDuringUpdate() throws Exception {
        bridge.setStatusInfo(
                ThingStatusInfoBuilder.create(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR).build());
        CountDownLatch oldRequestStarted = new CountDownLatch(1);
        CompletableFuture<ContentResponse> oldResponse = new CompletableFuture<>();
        ContentResponse rejected = response(HttpStatus.UNAUTHORIZED_401, "");
        ContentResponse token = response(HttpStatus.OK_200,
                "{\"access_token\":\"token\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
        ContentResponse locations = response(HttpStatus.OK_200, "{\"data\":[]}");
        when(request.send()).thenAnswer(invocation -> {
            oldRequestStarted.countDown();
            return oldResponse.orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
        }).thenReturn(token, locations);
        // The framework validates the merged configuration after disposing the old initialization.
        doAnswer(invocation -> {
            oldResponse.complete(rejected);
            return null;
        }).when(callback).validateConfigurationParameters(bridge, Map.of("apiKey", "key", "apiSecret", "new-secret"));

        handler.initialize();
        try {
            assertTrue(oldRequestStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            handler.handleConfigurationUpdate(Map.of("apiSecret", "new-secret"));

            assertEquals(ThingStatus.ONLINE, awaitStatus().getStatus());
        } finally {
            oldResponse.complete(rejected);
        }
    }

    @Test
    public void reinitializationRestoresAccessDeniedStatus() throws Exception {
        ContentResponse rejected = response(HttpStatus.UNAUTHORIZED_401, "");
        when(request.send()).thenReturn(rejected);
        handler.initialize();
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, awaitStatus().getStatusDetail());
        handler.dispose();

        handler = createHandler();
        handler.initialize();

        ThingStatusInfo restored = awaitStatus();
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, restored.getStatusDetail());
        String description = restored.getDescription();
        assertTrue(description != null
                && description.startsWith("@text/accounthandler.access-denied-waiting-until-to-reconnect"));
        verify(request).send();
    }

    private GardenaAccountHandler createHandler() {
        GardenaAccountHandler handler = new GardenaAccountHandler(bridge, httpClientFactory, webSocketFactory,
                timeZoneProvider);
        handler.setCallback(callback);
        return handler;
    }

    private ThingStatusInfo awaitStatus() throws InterruptedException {
        ThingStatusInfo status = statuses.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (status == null) {
            throw new AssertionError("No Gardena account status update");
        }
        return status;
    }

    private static ContentResponse response(int status, String body) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        return response;
    }
}
