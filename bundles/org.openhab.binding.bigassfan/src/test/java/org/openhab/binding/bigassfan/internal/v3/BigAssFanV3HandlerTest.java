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
package org.openhab.binding.bigassfan.internal.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants.*;
import static org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Channels.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests the connection lifecycle of {@link BigAssFanV3Handler} against fake fans listening on local sockets.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class BigAssFanV3HandlerTest {

    private static final int WAIT_MS = 5000;

    private final List<AutoCloseable> resources = new ArrayList<>();
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private @Nullable BigAssFanV3Handler handler;

    @AfterEach
    void tearDown() throws Exception {
        BigAssFanV3Handler current = handler;
        if (current != null) {
            current.dispose();
        }
        for (AutoCloseable resource : resources) {
            resource.close();
        }
    }

    @Test
    void invalidSpeedIsIgnoredAndLaterReportsAreStillProcessed() throws Exception {
        FakeFan fan = fakeFan();
        TestHandler testHandler = startHandler(new GatedSocket(fan.port(), Mode.CONNECT_IMMEDIATELY));
        Socket device = fan.accept();

        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, -1));
        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, BafProperties.MAX_FAN_SPEED));

        verify(callback, timeout(WAIT_MS)).stateUpdated(channel(testHandler, CHANNEL_FAN_SPEED), PercentType.HUNDRED);
        verify(callback, never()).stateUpdated(channel(testHandler, CHANNEL_FAN_SPEED_LEVEL), new DecimalType(-1));
    }

    @Test
    void relativeSpeedCommandAfterInvalidReportStartsFromLastValidLevel() throws Exception {
        FakeFan fan = fakeFan();
        TestHandler testHandler = startHandler(new GatedSocket(fan.port(), Mode.CONNECT_IMMEDIATELY));
        Socket device = fan.accept();
        readQueries(device);
        device.getOutputStream().write(stateFrame(BafProperties.FAN_MODE, BafProperties.MODE_ON));
        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, 3));
        verify(callback, timeout(WAIT_MS)).stateUpdated(channel(testHandler, CHANNEL_FAN_SPEED_LEVEL),
                new DecimalType(3));

        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, -1));
        // Frames are processed in order, so this update shows that the invalid report was handled.
        device.getOutputStream().write(stateFrame(BafProperties.FAN_MODE, BafProperties.MODE_OFF));
        verify(callback, timeout(WAIT_MS)).stateUpdated(channel(testHandler, CHANNEL_FAN_POWER), OnOffType.OFF);
        testHandler.handleCommand(channel(testHandler, CHANNEL_FAN_SPEED), IncreaseDecreaseType.INCREASE);

        assertArrayEquals(BafProtocol.frame(BafProtocol.writeProperty(BafProperties.FAN_SPEED, 4)), readFrame(device));
    }

    @Test
    void unexpectedErrorWhileProcessingReleasesTheConnection() throws Exception {
        FakeFan fan = fakeFan();
        TestHandler testHandler = startHandler(new GatedSocket(fan.port(), Mode.CONNECT_IMMEDIATELY));
        Socket device = fan.accept();
        doThrow(new IllegalStateException("test")).when(callback)
                .stateUpdated(eq(channel(testHandler, CHANNEL_FAN_SPEED_LEVEL)), any());

        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, 3));

        assertClosedByHandler(device);
        verify(callback, timeout(WAIT_MS)).statusUpdated(any(), communicationError());
    }

    @Test
    void disposeAbortsConnectionInProgress() throws Exception {
        FakeFan fan = fakeFan();
        GatedSocket socket = new GatedSocket(fan.port(), Mode.WAIT_FOR_RELEASE);
        TestHandler testHandler = startHandler(socket);
        assertTrue(socket.connectStarted.await(WAIT_MS, TimeUnit.MILLISECONDS));

        testHandler.dispose();

        assertTrue(socket.connectFinished.await(WAIT_MS, TimeUnit.MILLISECONDS));
        assertFalse(socket.isConnected());
        assertNull(fan.acceptNow());
    }

    @Test
    void lateConnectFromEarlierLifecycleDoesNotReplaceTheNewConnection() throws Exception {
        FakeFan oldFan = fakeFan();
        FakeFan newFan = fakeFan();
        // Simulates a connect that completes although dispose() closed the socket in the meantime.
        GatedSocket lateSocket = new GatedSocket(oldFan.port(), Mode.WAIT_FOR_RELEASE_IGNORING_CLOSE);
        TestHandler testHandler = startHandler(lateSocket, new GatedSocket(newFan.port(), Mode.CONNECT_IMMEDIATELY));
        assertTrue(lateSocket.connectStarted.await(WAIT_MS, TimeUnit.MILLISECONDS));

        reinitialize(testHandler);
        Socket newDevice = newFan.accept();
        readQueries(newDevice);

        lateSocket.release.countDown();
        assertClosedByHandler(oldFan.accept());

        testHandler.handleCommand(channel(testHandler, CHANNEL_FAN_POWER), OnOffType.ON);
        assertTrue(newDevice.getInputStream().read() >= 0, "The new connection must still be in use");
    }

    @Test
    void lateConnectFailureFromEarlierLifecycleIsIgnored() throws Exception {
        FakeFan newFan = fakeFan();
        GatedSocket failingSocket = new GatedSocket(0, Mode.WAIT_FOR_RELEASE_THEN_FAIL);
        TestHandler testHandler = startHandler(failingSocket, new GatedSocket(newFan.port(), Mode.CONNECT_IMMEDIATELY));
        assertTrue(failingSocket.connectStarted.await(WAIT_MS, TimeUnit.MILLISECONDS));

        reinitialize(testHandler);
        Socket newDevice = newFan.accept();
        readQueries(newDevice);

        failingSocket.release.countDown();
        assertTrue(failingSocket.connectFinished.await(WAIT_MS, TimeUnit.MILLISECONDS));

        verify(callback, after(500).never()).statusUpdated(any(), communicationError());
        testHandler.handleCommand(channel(testHandler, CHANNEL_FAN_POWER), OnOffType.ON);
        assertTrue(newDevice.getInputStream().read() >= 0, "The new connection must still be in use");
    }

    @Test
    void frameInProgressIsNotAppliedAfterDispose() throws Exception {
        FakeFan fan = fakeFan();
        TestHandler testHandler = startHandler(new GatedSocket(fan.port(), Mode.CONNECT_IMMEDIATELY));
        Socket device = fan.accept();
        readQueries(device);
        CountDownLatch inFrame = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // Hold the reader inside the frame, after it passed the connection check.
        doAnswer(invocation -> {
            inFrame.countDown();
            release.await(WAIT_MS, TimeUnit.MILLISECONDS);
            return null;
        }).when(callback).statusUpdated(any(), online());

        device.getOutputStream().write(stateFrame(BafProperties.FAN_SPEED, 3));
        assertTrue(inFrame.await(WAIT_MS, TimeUnit.MILLISECONDS));

        CompletableFuture<@Nullable Void> disposed = CompletableFuture.runAsync(testHandler::dispose);
        try {
            disposed.get(300, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // dispose() waits for the frame in progress; let the frame finish.
        }
        release.countDown();
        disposed.get(WAIT_MS, TimeUnit.MILLISECONDS);
        clearInvocations(callback);

        verify(callback, after(500).never()).stateUpdated(any(), any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    private TestHandler startHandler(Socket... sockets) {
        Thing thing = ThingBuilder.create(THING_TYPE_FAN_V3, "test")
                .withConfiguration(new Configuration(Map.of("host", "fan.invalid", "refreshInterval", 60))).build();
        thing = ThingBuilder.create(THING_TYPE_FAN_V3, thing.getUID()).withConfiguration(thing.getConfiguration())
                .withChannel(ChannelBuilder.create(new ChannelUID(thing.getUID(), CHANNEL_FAN_POWER), "Switch").build())
                .withChannel(ChannelBuilder.create(new ChannelUID(thing.getUID(), CHANNEL_FAN_SPEED), "Dimmer").build())
                .withChannel(ChannelBuilder.create(new ChannelUID(thing.getUID(), CHANNEL_FAN_SPEED_LEVEL), "Number")
                        .build())
                .build();
        TestHandler testHandler = new TestHandler(thing, sockets);
        testHandler.setCallback(callback);
        handler = testHandler;
        testHandler.initialize();
        return testHandler;
    }

    /** The same sequence {@code BaseThingHandler.thingUpdated()} runs after a configuration change. */
    private void reinitialize(TestHandler testHandler) {
        testHandler.dispose();
        testHandler.initialize();
    }

    private static ChannelUID channel(TestHandler testHandler, String id) {
        return new ChannelUID(testHandler.getThing().getUID(), id);
    }

    @SuppressWarnings("null") // Mockito matchers return null while the verification is recorded.
    private static ThingStatusInfo communicationError() {
        return argThat(BigAssFanV3HandlerTest::isCommunicationError);
    }

    @SuppressWarnings("null") // Mockito matchers return null while the stubbing is recorded.
    private static ThingStatusInfo online() {
        return argThat(info -> info != null && info.getStatus() == ThingStatus.ONLINE);
    }

    private static boolean isCommunicationError(@Nullable ThingStatusInfo info) {
        return info != null && info.getStatus() == ThingStatus.OFFLINE
                && info.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR;
    }

    private FakeFan fakeFan() throws IOException {
        FakeFan fan = new FakeFan();
        resources.add(fan);
        return fan;
    }

    /** Consumes the capability and state queries the handler sends after connecting. */
    private static void readQueries(Socket device) throws IOException {
        device.setSoTimeout(WAIT_MS);
        InputStream input = device.getInputStream();
        int delimiters = 0;
        // Each query is framed by a leading and a trailing delimiter.
        while (delimiters < 4) {
            int b = input.read();
            assertTrue(b >= 0, "Connection closed before the queries arrived");
            if (b == 0xC0) {
                delimiters++;
            }
        }
    }

    /** Reads one frame, including its leading and trailing delimiter. */
    private static byte[] readFrame(Socket device) throws IOException {
        device.setSoTimeout(WAIT_MS);
        InputStream input = device.getInputStream();
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        int delimiters = 0;
        while (delimiters < 2) {
            int b = input.read();
            assertTrue(b >= 0, "Connection closed before a frame arrived");
            frame.write(b);
            if (b == 0xC0) {
                delimiters++;
            }
        }
        return frame.toByteArray();
    }

    private static void assertClosedByHandler(Socket device) throws IOException {
        device.setSoTimeout(WAIT_MS);
        InputStream input = device.getInputStream();
        try {
            // Skip the queries sent before the connection was closed.
            int b;
            do {
                b = input.read();
            } while (b >= 0);
        } catch (SocketTimeoutException e) {
            fail("The handler did not close the connection");
        } catch (SocketException e) {
            // Connection reset: closed as well.
        }
    }

    /**
     * Builds a framed state report carrying one numeric property: Root{2: {4: {2: {field: value}}}}.
     */
    private static byte[] stateFrame(int field, long value) {
        ByteArrayOutputStream property = new ByteArrayOutputStream();
        BafProtocol.writeVarint(property, (long) field << 3);
        BafProtocol.writeVarint(property, value);
        byte[] message = lengthDelimited(2, lengthDelimited(4, lengthDelimited(2, property.toByteArray())));
        return BafProtocol.frame(message);
    }

    private static byte[] lengthDelimited(int field, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BafProtocol.writeVarint(out, ((long) field << 3) | 2);
        BafProtocol.writeVarint(out, body.length);
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static class TestHandler extends BigAssFanV3Handler {
        private final Queue<Socket> sockets;

        TestHandler(Thing thing, Socket... sockets) {
            super(thing);
            this.sockets = new ConcurrentLinkedQueue<>(List.of(sockets));
        }

        @Override
        Socket createSocket() {
            Socket socket = sockets.poll();
            return socket != null ? socket : new GatedSocket(0, Mode.WAIT_FOR_RELEASE_THEN_FAIL);
        }
    }

    private static class FakeFan implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> accepted = new ArrayList<>();

        FakeFan() throws IOException {
        }

        int port() {
            return server.getLocalPort();
        }

        Socket accept() throws IOException {
            server.setSoTimeout(WAIT_MS);
            Socket socket = server.accept();
            accepted.add(socket);
            return socket;
        }

        @Nullable
        Socket acceptNow() throws IOException {
            server.setSoTimeout(100);
            try {
                return accept();
            } catch (SocketTimeoutException e) {
                return null;
            }
        }

        @Override
        public void close() throws IOException {
            for (Socket socket : accepted) {
                socket.close();
            }
            server.close();
        }
    }

    private enum Mode {
        CONNECT_IMMEDIATELY,
        WAIT_FOR_RELEASE,
        WAIT_FOR_RELEASE_IGNORING_CLOSE,
        WAIT_FOR_RELEASE_THEN_FAIL
    }

    /**
     * Connects to a local fake fan instead of the configured host, optionally only after {@link #release} is
     * counted down. Like a real {@code Socket.connect()}, the wait does not react to interruption; unless told to
     * ignore it, closing the socket aborts the wait.
     */
    private static class GatedSocket extends Socket {
        private final int port;
        private final Mode mode;
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch connectStarted = new CountDownLatch(1);
        final CountDownLatch connectFinished = new CountDownLatch(1);
        private volatile boolean closeRequested;

        GatedSocket(int port, Mode mode) {
            this.port = port;
            this.mode = mode;
            if (mode == Mode.CONNECT_IMMEDIATELY) {
                release.countDown();
            }
        }

        @Override
        public void connect(@Nullable SocketAddress endpoint, int timeout) throws IOException {
            connectStarted.countDown();
            try {
                awaitRelease();
                if (mode == Mode.WAIT_FOR_RELEASE_THEN_FAIL) {
                    throw new ConnectException("Connection refused");
                }
                super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeout);
            } finally {
                connectFinished.countDown();
            }
        }

        private void awaitRelease() throws SocketException {
            boolean interrupted = false;
            try {
                while (true) {
                    try {
                        if (release.await(10, TimeUnit.MILLISECONDS)) {
                            return;
                        }
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                    if (closeRequested && mode != Mode.WAIT_FOR_RELEASE_IGNORING_CLOSE) {
                        throw new SocketException("Socket closed");
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public synchronized void close() throws IOException {
            closeRequested = true;
            if (mode == Mode.WAIT_FOR_RELEASE_IGNORING_CLOSE && !isConnected()) {
                return;
            }
            super.close();
        }
    }
}
