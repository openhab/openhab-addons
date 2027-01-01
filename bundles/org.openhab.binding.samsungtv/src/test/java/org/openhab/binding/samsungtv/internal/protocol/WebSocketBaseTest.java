/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.samsungtv.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.ClientUpgradeRequest;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.samsungtv.internal.config.SamsungTvConfiguration;
import org.openhab.binding.samsungtv.internal.handler.SamsungTvHandler;
import org.openhab.binding.samsungtv.internal.service.RemoteControllerService;
import org.openhab.core.io.net.http.WebSocketFactory;

/**
 * Tests for {@link WebSocketBase}
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class WebSocketBaseTest {

    private static final URI REMOTE_URI = URI.create("wss://192.168.1.10:8002/api/v2/channels/samsung.remote.control");
    private static final URI REMOTE_URI_WITH_TOKEN = URI.create(REMOTE_URI + "?token=12345678");

    private final List<ClientUpgradeRequest> requests = new ArrayList<>();
    private final List<CompletableFuture<Session>> upgrades = new ArrayList<>();
    private final List<Runnable> queued = new ArrayList<>();
    private Runnable beforePendingCheck = () -> {
    };
    private Runnable afterPendingCheck = () -> {
    };
    private Runnable duringReconnect = () -> {
    };
    private final WebSocketClient client = new WebSocketClient() {
        @Override
        @NonNullByDefault({})
        public CompletableFuture<Session> connect(Object websocket, ClientUpgradeRequest request) {
            CompletableFuture<Session> upgrade = new CompletableFuture<>() {
                @Override
                public boolean isDone() {
                    beforePendingCheck.run();
                    boolean done = super.isDone();
                    afterPendingCheck.run();
                    return done;
                }
            };
            requests.add(request);
            upgrades.add(upgrade);
            return upgrade;
        }
    };
    private @NonNullByDefault({}) WebSocketRemote webSocketRemote;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() throws Exception {
        SamsungTvHandler handler = mock(SamsungTvHandler.class);
        handler.configuration = new SamsungTvConfiguration();
        WebSocketFactory webSocketFactory = mock(WebSocketFactory.class);
        when(webSocketFactory.createWebSocketClient(anyString(), any())).thenReturn(client);
        when(handler.getWebSocketFactory()).thenReturn(webSocketFactory);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        doAnswer(invocation -> {
            queued.add(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        }).when(scheduler).schedule(any(Runnable.class), eq((long) WebSocketBase.UPGRADE_RETRY_DELAY_SECONDS),
                eq(TimeUnit.SECONDS));
        doAnswer(invocation -> {
            duringReconnect.run();
            return mock(ScheduledFuture.class);
        }).when(scheduler).schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS));
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(),
                any());
        when(handler.getScheduler()).thenReturn(scheduler);
        RemoteControllerService service = new RemoteControllerService("192.168.1.10", 8002, false, handler);
        webSocketRemote = new WebSocketRemote(
                new RemoteControllerWebSocket("192.168.1.10", 8002, "openHAB", "openHAB", service));
    }

    @Test
    public void upgradeRequestHasTimeout() throws Exception {
        webSocketRemote.connect(REMOTE_URI);

        assertEquals(1, requests.size());
        assertEquals(REMOTE_URI, requests.get(0).getRequestURI());
        assertEquals(TimeUnit.SECONDS.toMillis(WebSocketBase.UPGRADE_TIMEOUT_SECONDS), requests.get(0).getTimeout());
    }

    @Test
    public void connectWhileTheUpgradeIsPendingDoesNotConnectAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        webSocketRemote.connect(REMOTE_URI);
        assertEquals(1, requests.size());

        failUpgrade(0);
        webSocketRemote.connect(REMOTE_URI);
        assertEquals(2, requests.size());

        failUpgrade(1);
        assertEquals(2, requests.size());
    }

    @Test
    public void retryFailingDuringConnectDoesNotCostTheNextRetry() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(0);
        afterPendingCheck = () -> upgrades.get(1).completeExceptionally(new TimeoutException());
        webSocketRemote.connect(REMOTE_URI);
        runQueued();
        assertEquals(2, requests.size());

        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(2);
        assertEquals(4, requests.size());
    }

    @Test
    public void failedUpgradeIsTriedOnceMore() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(0);
        assertEquals(2, requests.size());
        assertEquals(TimeUnit.SECONDS.toMillis(WebSocketBase.UPGRADE_TIMEOUT_SECONDS), requests.get(1).getTimeout());

        failUpgrade(1);
        assertEquals(2, requests.size());
    }

    @Test
    public void connectBeforeTheRetryReplacesIt() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        upgrades.get(0).completeExceptionally(new TimeoutException());
        assertEquals(1, requests.size());

        webSocketRemote.connect(REMOTE_URI);
        runQueued();
        assertEquals(2, requests.size());

        failUpgrade(1);
        assertEquals(3, requests.size());
    }

    @Test
    public void onlyTheLatestFailedUpgradeIsTriedAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        upgrades.get(0).completeExceptionally(new TimeoutException());
        webSocketRemote.connect(REMOTE_URI);
        upgrades.get(1).completeExceptionally(new TimeoutException());

        queued.remove(0).run();
        assertEquals(2, requests.size());

        runQueued();
        assertEquals(3, requests.size());
    }

    @Test
    public void upgradeOpeningDuringConnectDoesNotConnectAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        beforePendingCheck = () -> completeUpgrade(0);
        webSocketRemote.connect(REMOTE_URI);

        assertEquals(1, requests.size());
    }

    @Test
    public void retryUsesTheTokenReceivedWhileTheUpgradeWasPending() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        webSocketRemote.connect(REMOTE_URI_WITH_TOKEN);
        failUpgrade(0);

        assertEquals(2, requests.size());
        assertEquals(REMOTE_URI_WITH_TOKEN, requests.get(1).getRequestURI());
    }

    @Test
    public void reconnectUsesTheTokenReceivedWhileConnected() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        completeUpgrade(0);
        webSocketRemote.connect(REMOTE_URI_WITH_TOKEN);
        assertEquals(1, requests.size());

        webSocketRemote.onWebSocketClose(1006, "Disconnected");
        assertEquals(2, requests.size());
        assertEquals(REMOTE_URI_WITH_TOKEN, requests.get(1).getRequestURI());
    }

    @Test
    public void closedWebSocketDoesNotReconnect() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        completeUpgrade(0);
        webSocketRemote.close();
        webSocketRemote.onWebSocketClose(1006, "Disconnected");

        assertEquals(1, requests.size());
    }

    @Test
    @Timeout(10)
    public void closeDuringReconnectCancelsTheNewUpgrade() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        completeUpgrade(0);
        Thread closing = new Thread(webSocketRemote::close);
        closing.setDaemon(true);
        duringReconnect = () -> {
            closing.start();
            while (closing.isAlive() && closing.getState() != Thread.State.BLOCKED
                    && !Thread.currentThread().isInterrupted()) {
                Thread.onSpinWait();
            }
        };
        webSocketRemote.onWebSocketClose(1006, "Disconnected");
        closing.join();

        assertEquals(2, requests.size());
        assertTrue(upgrades.get(1).isCancelled());
    }

    @Test
    public void connectAfterTheRetryFailedConnectsAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(0);
        failUpgrade(1);
        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(2);

        assertEquals(4, requests.size());
    }

    @Test
    public void failedReconnectAfterARetriedConnectIsTriedOnceMore() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        failUpgrade(0);
        completeUpgrade(1);
        webSocketRemote.onWebSocketClose(1006, "Disconnected");
        assertEquals(3, requests.size());

        failUpgrade(2);
        assertEquals(4, requests.size());

        failUpgrade(3);
        assertEquals(4, requests.size());
    }

    @Test
    public void closedUpgradeIsNotTriedAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        webSocketRemote.close();
        runQueued();

        assertEquals(1, requests.size());
    }

    @Test
    public void upgradeClosedBeforeTheRetryIsNotTriedAgain() throws Exception {
        webSocketRemote.connect(REMOTE_URI);
        upgrades.get(0).completeExceptionally(new TimeoutException());
        webSocketRemote.close();
        runQueued();

        assertEquals(1, requests.size());
    }

    @SuppressWarnings("null")
    private void completeUpgrade(int index) {
        Session session = mock(Session.class, RETURNS_DEEP_STUBS);
        when(session.isOpen()).thenReturn(true);
        webSocketRemote.onWebSocketConnect(session);
        upgrades.get(index).complete(session);
        runQueued();
    }

    private void failUpgrade(int index) {
        upgrades.get(index).completeExceptionally(new TimeoutException());
        runQueued();
    }

    private void runQueued() {
        List<Runnable> tasks = new ArrayList<>(queued);
        queued.clear();
        tasks.forEach(Runnable::run);
    }
}
