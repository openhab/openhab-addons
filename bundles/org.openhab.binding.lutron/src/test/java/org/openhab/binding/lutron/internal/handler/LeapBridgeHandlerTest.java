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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests connection recovery through the LEAP handler lifecycle.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
@Timeout(20)
class LeapBridgeHandlerTest {
    private static final String INITIALIZATION_RESPONSES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition"},"Body":{"Devices":[]}}
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            """;

    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final Bridge bridge = mock(Bridge.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Queue<SSLSocket> sockets = new ArrayDeque<>();
    private final BlockingQueue<ThingStatusInfo> statuses = new LinkedBlockingQueue<>();
    private final BlockingQueue<ScheduledTask> tasks = new LinkedBlockingQueue<>();
    private final BlockingQueue<Runnable> heartbeats = new LinkedBlockingQueue<>();
    private final LeapBridgeHandler handler = new LeapBridgeHandler(bridge, scheduler) {
        @Override
        SSLSocket createSocket(SSLSocketFactory factory) {
            return sockets.remove();
        }
    };

    @BeforeEach
    void setUp(@TempDir Path directory) throws Exception {
        Path keystoreFile = directory.resolve("test-keystore");
        char[] password = "test-password".toCharArray();
        KeyStore keystore = KeyStore.getInstance(KeyStore.getDefaultType());
        keystore.load(null, password);
        try (OutputStream output = Files.newOutputStream(keystoreFile)) {
            keystore.store(output, password);
        }
        AtomicReference<ThingStatusInfo> status = new AtomicReference<>(
                new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(bridge.getUID()).thenReturn(new ThingUID("lutron:leapbridge:test"));
        when(bridge.getConfiguration()).thenReturn(new Configuration(Map.of("ipAddress", "127.0.0.1", "keystore",
                keystoreFile.toString(), "keystorePassword", new String(password), "reconnect", 2)));
        when(bridge.getStatusInfo()).thenAnswer(invocation -> status.get());
        doAnswer(invocation -> {
            ThingStatusInfo info = invocation.getArgument(1);
            status.set(info);
            statuses.add(info);
            return null;
        }).when(callback).statusUpdated(any(), any());
        handler.setCallback(callback);

        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            tasks.add(new ScheduledTask(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    future));
            return future;
        });
        when(scheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    heartbeats.add(invocation.getArgument(0));
                    return mock(ScheduledFuture.class);
                });
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    @Test
    void retriesAfterEofAndRepeatedConnectionFailures() throws IOException {
        PipedOutputStream first = startOnline(false, new AtomicBoolean());
        SSLSocket refused = mock(SSLSocket.class);
        doThrow(new ConnectException("Connection refused")).when(refused).connect(any(), anyInt());
        SSLSocket timedOut = mock(SSLSocket.class);
        doThrow(new SocketTimeoutException("Handshake timed out")).when(timedOut).startHandshake();
        SSLSocket unresolved = mock(SSLSocket.class);
        doThrow(new UnknownHostException("Bridge hostname unavailable")).when(unresolved).connect(any(), anyInt());
        sockets.add(refused);
        sockets.add(timedOut);
        sockets.add(unresolved);
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(refused).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(timedOut).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(unresolved).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);

        recovered.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES);
    }

    @Test
    void reconnectsAfterReadFailure() throws IOException {
        PipedOutputStream first = startOnline(true, new AtomicBoolean());
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        first.close();

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);
    }

    @Test
    void reconnectsAfterWriteFailure() throws IOException {
        AtomicBoolean failWrites = new AtomicBoolean();
        startOnline(false, failWrites);
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        failWrites.set(true);
        handler.sendCommand(new LeapCommand(Request.ping()));

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);
    }

    @Test
    void reconnectsWhenHeartbeatGetsNoReply() throws IOException, InterruptedException {
        startOnline(false, new AtomicBoolean());
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());
        Runnable heartbeat = heartbeats.poll(5, TimeUnit.SECONDS);
        assertNotNull(heartbeat);
        heartbeat.run();

        nextTask(30, TimeUnit.SECONDS).command().run();

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        heartbeat.run();
        assertTrue(tasks.isEmpty());
        finishInitialization(recovered);
    }

    @Test
    void disposalCancelsPendingReconnect() throws IOException {
        PipedOutputStream first = startOnline(false, new AtomicBoolean());
        first.close();
        assertLostConnection();
        ScheduledTask reconnect = nextTask(0, TimeUnit.MINUTES);
        handler.dispose();
        verify(reconnect.future()).cancel(true);

        // A task already dispatched by the scheduler can still enter the handler.
        reconnect.command().run();

        assertTrue(tasks.isEmpty());
        assertTrue(statuses.isEmpty());
    }

    private PipedOutputStream startOnline(boolean failOnEof, AtomicBoolean failWrites) throws IOException {
        PipedOutputStream hub = addConnection(failOnEof, failWrites);
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(hub);
        return hub;
    }

    private PipedOutputStream addConnection(boolean failOnEof, AtomicBoolean failWrites) throws IOException {
        PipedOutputStream hub = new PipedOutputStream();
        PipedInputStream input = new PipedInputStream(hub) {
            @Override
            public synchronized int read(byte @Nullable [] bytes, int offset, int length) throws IOException {
                int count = super.read(bytes, offset, length);
                if (count == -1 && failOnEof) {
                    throw new IOException("Connection reset");
                }
                return count;
            }
        };
        OutputStream output = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                if (failWrites.get()) {
                    throw new IOException("Connection reset");
                }
            }
        };
        SSLSocket socket = mock(SSLSocket.class);
        when(socket.getInputStream()).thenReturn(input);
        when(socket.getOutputStream()).thenReturn(output);
        doAnswer(invocation -> {
            input.close();
            hub.close();
            return null;
        }).when(socket).close();
        sockets.add(socket);
        return hub;
    }

    private void finishInitialization(PipedOutputStream hub) throws IOException {
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        hub.write(INITIALIZATION_RESPONSES.getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    private void assertLostConnection() {
        ThingStatusInfo status = assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("Connection lost", status.getDescription());
    }

    private ThingStatusInfo assertStatus(ThingStatus expectedStatus, ThingStatusDetail expectedDetail) {
        try {
            ThingStatusInfo status = statuses.poll(5, TimeUnit.SECONDS);
            assertNotNull(status);
            assertEquals(expectedStatus, status.getStatus());
            assertEquals(expectedDetail, status.getStatusDetail());
            return status;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private ScheduledTask nextTask(long delay, TimeUnit unit) {
        try {
            ScheduledTask task = tasks.poll(5, TimeUnit.SECONDS);
            assertNotNull(task);
            assertEquals(delay, task.delay());
            assertEquals(unit, task.unit());
            return task;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private record ScheduledTask(Runnable command, long delay, TimeUnit unit, ScheduledFuture<?> future) {
    }
}
