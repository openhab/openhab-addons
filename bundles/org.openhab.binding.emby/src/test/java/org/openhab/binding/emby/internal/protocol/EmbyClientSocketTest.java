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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
                    return CompletableFuture.completedFuture(openSession(new AtomicBoolean(true), new AtomicInteger()));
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

    @Test
    @Timeout(5)
    public void openDoesNotPublishOnlineForAClosedSession() throws Exception {
        CountDownLatch opened = new CountDownLatch(1);
        RecordingListener listener = new RecordingListener(opened, new AtomicBoolean());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> CompletableFuture
                        .completedFuture(openSession(new AtomicBoolean(false), new AtomicInteger())));

        socket.open();

        assertThat(opened.await(300, TimeUnit.MILLISECONDS), is(false));
        assertThat(socket.isConnected(), is(false));
        socket.close();
    }

    @Test
    @Timeout(5)
    public void closedSessionAfterUpgradeTriggersAnotherReconnect() throws Exception {
        AtomicInteger connects = new AtomicInteger();
        CountDownLatch opened = new CountDownLatch(1);
        RecordingListener listener = new RecordingListener(opened, new AtomicBoolean());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> {
                    if (connects.incrementAndGet() == 1) {
                        return CompletableFuture
                                .completedFuture(openSession(new AtomicBoolean(false), new AtomicInteger()));
                    }
                    return CompletableFuture.completedFuture(openSession(new AtomicBoolean(true), new AtomicInteger()));
                });

        socket.attemptReconnect();

        assertTrue(opened.await(5, TimeUnit.SECONDS), "closed first session should be followed by a successful retry");
        assertThat(socket.isConnected(), is(true));
        socket.close();
    }

    @Test
    @Timeout(5)
    public void timedOutUpgradeClosesALateSession() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        DelayedSessionFuture pending = new DelayedSessionFuture();
        AtomicReference<EmbyClientSocket.EmbyWebSocketListener> endpoint = new AtomicReference<>();
        RecordingListener listener = new RecordingListener(new CountDownLatch(1), new AtomicBoolean());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> {
                    endpoint.set((EmbyClientSocket.EmbyWebSocketListener) websocket);
                    return pending;
                }, 50);

        assertThrows(TimeoutException.class, socket::open);

        Session late = openSession(new AtomicBoolean(true), new AtomicInteger(), closed);
        EmbyClientSocket.EmbyWebSocketListener connecting = endpoint.get();
        assertNotNull(connecting);
        connecting.onConnect(late);
        pending.complete(late);

        assertTrue(closed.await(2, TimeUnit.SECONDS), "late upgrade session should be closed");
        assertThat(socket.isConnected(), is(false));
        socket.close();
    }

    @Test
    @Timeout(5)
    public void closeAndErrorFromAbandonedSessionDoNotDropReplacement() throws Exception {
        AtomicBoolean closedCallback = new AtomicBoolean();
        RecordingListener listener = new RecordingListener(new CountDownLatch(1), closedCallback);
        Session abandoned = openSession(new AtomicBoolean(true), new AtomicInteger());
        Session replacement = openSession(new AtomicBoolean(true), new AtomicInteger());
        DelayedSessionFuture first = new DelayedSessionFuture();
        AtomicInteger connects = new AtomicInteger();
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> {
                    if (connects.incrementAndGet() == 1) {
                        return first;
                    }
                    return CompletableFuture.completedFuture(replacement);
                }, 50);

        assertThrows(TimeoutException.class, socket::open);
        socket.open();
        assertThat(socket.isConnected(), is(true));

        first.complete(abandoned);
        EmbyClientSocket.EmbyWebSocketListener callbacks = socket.new EmbyWebSocketListener();
        callbacks.onClose(abandoned, 1006, "abandoned");
        callbacks.onError(abandoned, new IOException("stale session"));

        assertThat(socket.isConnected(), is(true));
        assertThat(closedCallback.get(), is(false));
        socket.close();
    }

    @Test
    @Timeout(5)
    public void closeOfCurrentSessionClearsConnection() throws Exception {
        AtomicBoolean closedCallback = new AtomicBoolean();
        RecordingListener listener = new RecordingListener(new CountDownLatch(1), closedCallback);
        Session current = openSession(new AtomicBoolean(true), new AtomicInteger());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> CompletableFuture.completedFuture(current));

        socket.open();
        assertThat(socket.isConnected(), is(true));

        socket.new EmbyWebSocketListener().onClose(current, 1000, "normal");

        assertThat(closedCallback.get(), is(true));
        socket.close();
        assertThat(socket.isConnected(), is(false));
    }

    @Test
    @Timeout(5)
    public void playbackFromAbandonedSessionIsIgnoredAfterReplacement() throws Exception {
        AtomicInteger events = new AtomicInteger();
        RecordingListener listener = new RecordingListener(new CountDownLatch(1), new AtomicBoolean(), events);
        Session abandoned = openSession(new AtomicBoolean(true), new AtomicInteger());
        Session replacement = openSession(new AtomicBoolean(true), new AtomicInteger());
        EmbyClientSocket socket = new EmbyClientSocket(listener, URI.create("ws://127.0.0.1:8096"), requireScheduler(),
                (websocket, uri, request) -> CompletableFuture.completedFuture(replacement));

        socket.open();
        assertThat(socket.isConnected(), is(true));

        String payload = "{\"MessageType\":\"Sessions\",\"Data\":[{\"DeviceName\":\"Nook TV\",\"DeviceId\":\"abc\",\"Id\":\"sess1\"}]}";
        EmbyClientSocket.EmbyWebSocketListener callbacks = socket.new EmbyWebSocketListener();
        callbacks.onMessage(abandoned, payload);
        assertThat(events.get(), is(0));

        callbacks.onMessage(replacement, payload);
        assertThat(events.get(), is(1));
        socket.close();
    }

    private ScheduledExecutorService requireScheduler() {
        ScheduledExecutorService local = scheduler;
        if (local == null) {
            throw new IllegalStateException("scheduler");
        }
        return local;
    }

    private static Session openSession(AtomicBoolean open, AtomicInteger closes) {
        return openSession(open, closes, null);
    }

    private static Session openSession(AtomicBoolean open, AtomicInteger closes, @Nullable CountDownLatch closed) {
        return (Session) Proxy.newProxyInstance(Session.class.getClassLoader(), new Class<?>[] { Session.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("isOpen".equals(name)) {
                        return open.get();
                    }
                    if ("close".equals(name) || "disconnect".equals(name)) {
                        open.set(false);
                        closes.incrementAndGet();
                        if (closed != null) {
                            closed.countDown();
                        }
                        return null;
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
                    if ("equals".equals(name)) {
                        Object other = args[0];
                        return Boolean.valueOf(
                                other != null && System.identityHashCode(proxy) == System.identityHashCode(other)
                                        && proxy.getClass().equals(other.getClass()));
                    }
                    if ("hashCode".equals(name)) {
                        return System.identityHashCode(proxy);
                    }
                    if (method.getReturnType() == void.class) {
                        return null;
                    }
                    return null;
                });
    }

    /**
     * Future that throws {@link CancellationException} after {@code cancel(true)},
     * matching Jetty's public upgrade future when cancel races the core complete.
     */
    private static final class DelayedSessionFuture implements Future<Session> {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile @Nullable Session session;
        private volatile boolean cancelled;

        void complete(Session completed) {
            this.session = completed;
            done.countDown();
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            cancelled = true;
            done.countDown();
            return true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return done.getCount() == 0;
        }

        @Override
        public Session get() throws InterruptedException {
            done.await();
            if (cancelled) {
                throw new CancellationException();
            }
            Session local = session;
            if (local == null) {
                throw new CancellationException();
            }
            return local;
        }

        @Override
        public Session get(long timeout, @Nullable TimeUnit unit) throws InterruptedException, TimeoutException {
            if (!done.await(timeout, unit != null ? unit : TimeUnit.MILLISECONDS)) {
                throw new TimeoutException();
            }
            return get();
        }
    }

    private static final class RecordingListener implements EmbyClientSocketEventListener {
        private final CountDownLatch opened;
        private final AtomicBoolean closed;
        private final AtomicInteger events;

        RecordingListener(CountDownLatch opened, AtomicBoolean closed) {
            this(opened, closed, new AtomicInteger());
        }

        RecordingListener(CountDownLatch opened, AtomicBoolean closed, AtomicInteger events) {
            this.opened = opened;
            this.closed = closed;
            this.events = events;
        }

        @Override
        public void handleEvent(EmbyPlayStateModel playstate, Session originating) {
            events.incrementAndGet();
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
