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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.emby.internal.model.EmbyPlayStateModel;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyClientSocketTest {

    private @Nullable ScheduledExecutorService scheduler;

    @BeforeEach
    public void setUp() {
        scheduler = Executors.newSingleThreadScheduledExecutor();
    }

    @AfterEach
    public void tearDown() {
        ScheduledExecutorService local = scheduler;
        if (local != null) {
            local.shutdownNow();
        }
    }

    @Test
    @Timeout(10)
    public void failedReconnectAttemptRecoversOnTheNextTry() throws Exception {
        AtomicInteger connects = new AtomicInteger();
        CountDownLatch opened = new CountDownLatch(1);
        RecordingListener listener = new RecordingListener(opened, new AtomicBoolean());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> {
                    if (connects.incrementAndGet() == 1) {
                        return CompletableFuture.failedFuture(new IOException("connect failed"));
                    }
                    return CompletableFuture.completedFuture(openSession());
                });

        socket.attemptReconnect();

        assertTrue(opened.await(5, TimeUnit.SECONDS), "reconnect should recover after the first failed attempt");
        assertThat(connects.get() >= 2, is(true));
        assertThat(socket.isConnected(), is(true));
        socket.close();
    }

    @Test
    @Timeout(5)
    public void closeCancelsInFlightUpgradeAndDoesNotPublishOpened() throws Exception {
        CountDownLatch upgradeStarted = new CountDownLatch(1);
        CountDownLatch opened = new CountDownLatch(1);
        CompletableFuture<Session> pending = new CompletableFuture<>();
        RecordingListener listener = new RecordingListener(opened, new AtomicBoolean());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> {
                    upgradeStarted.countDown();
                    return pending;
                });

        socket.attemptReconnect();
        assertTrue(upgradeStarted.await(2, TimeUnit.SECONDS));
        socket.close();

        assertThat(opened.await(300, TimeUnit.MILLISECONDS), is(false));
        assertThat(pending.isCancelled(), is(true));
        assertThat(socket.isConnected(), is(false));
    }

    private ScheduledExecutorService requireScheduler() {
        ScheduledExecutorService local = scheduler;
        if (local == null) {
            throw new IllegalStateException("scheduler");
        }
        return local;
    }

    private static Session openSession() {
        return (Session) Proxy.newProxyInstance(Session.class.getClassLoader(), new Class<?>[] { Session.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("isOpen".equals(name)) {
                        return Boolean.TRUE;
                    }
                    if ("isSecure".equals(name)) {
                        return Boolean.FALSE;
                    }
                    if ("getProtocolVersion".equals(name)) {
                        return "13";
                    }
                    if ("toString".equals(name)) {
                        return "stub-session";
                    }
                    if (method.getReturnType() == void.class) {
                        return null;
                    }
                    return null;
                });
    }

    private static final class RecordingListener implements EmbyClientSocketEventListener {
        private final CountDownLatch opened;
        private final AtomicBoolean closed;

        RecordingListener(CountDownLatch opened, AtomicBoolean closed) {
            this.opened = opened;
            this.closed = closed;
        }

        @Override
        public void handleEvent(EmbyPlayStateModel playstate) {
        }

        @Override
        public void onConnectionOpened() {
            opened.countDown();
        }

        @Override
        public void onConnectionClosed() {
            closed.set(true);
        }
    }
}
