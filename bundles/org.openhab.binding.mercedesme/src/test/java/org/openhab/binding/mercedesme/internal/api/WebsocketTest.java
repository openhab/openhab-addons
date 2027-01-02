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
package org.openhab.binding.mercedesme.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.config.AccountConfiguration;
import org.openhab.binding.mercedesme.internal.handler.AccountHandlerMock;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.test.storage.VolatileStorageService;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsUnlock;
import com.daimler.mbcarkit.proto.VehicleEvents.AcknowledgeRefreshVehicleStatusUpdates;
import com.daimler.mbcarkit.proto.VehicleEvents.PushMessage;
import com.daimler.mbcarkit.proto.VehicleEvents.RefreshVehicleStatus;
import com.daimler.mbcarkit.proto.VehicleEvents.RefreshVehicleStatusUpdate;
import com.daimler.mbcarkit.proto.VehicleEvents.RefreshVehicleStatusUpdateState;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link WebsocketTest} regression tests for the missed-pong watchdog: a still-outstanding ping must not have
 * its timestamp reset by a later {@code doRefresh()} tick, and the {@code PONG_TIMEOUT_MS} boundary itself
 * counts as overdue.
 *
 * @author Bernd Weymann - Initial contribution
 * @author Simon Spielmann - Tests for the command write listener
 */
@NonNullByDefault
public class WebsocketTest {

    private Websocket newConnectedWebsocket() {
        AccountHandlerMock accountHandler = new AccountHandlerMock();
        Websocket ws = new WebsocketMock(accountHandler, mock(HttpClient.class), new AccountConfiguration(),
                mock(LocaleProvider.class), new VolatileStorageService().getStorage(""));
        ws.onConnect(mock(Session.class));
        return ws;
    }

    @Test
    void sendPingDoesNotResetTimestampWhileAPingIsOutstanding() {
        Websocket ws = newConnectedWebsocket();
        ws.sendPing();
        Instant firstPingSentAt = ws.pingSentAt.get();
        assertNotNull(firstPingSentAt, "sendPing() must record a timestamp for the outstanding ping");

        // a later doRefresh() tick before any pong arrived must not restart the watchdog clock
        ws.sendPing();
        assertEquals(firstPingSentAt, ws.pingSentAt.get(),
                "sendPing() must not overwrite the timestamp of a still-outstanding ping");
    }

    @Test
    void handlePongClearsOutstandingPingSoTheNextSendPingStartsANewWatchdog() {
        Websocket ws = newConnectedWebsocket();
        ws.sendPing();
        assertNotNull(ws.pingSentAt.get());

        ws.onPong(ByteBuffer.allocate(0));
        assertNull(ws.pingSentAt.get(), "handlePong() (via onPong) must clear pingSentAt once a pong is received");

        ws.sendPing();
        assertNotNull(ws.pingSentAt.get(),
                "sendPing() must start tracking a new ping after the previous one was answered");
    }

    @Test
    void isPongOverdueUsesInclusiveTimeoutBoundary() {
        Websocket ws = newConnectedWebsocket();
        // exactly on the boundary: Duration.toMillis() truncates, so only ">=" catches it
        ws.pingSentAt.set(Instant.now().minusMillis(Websocket.PONG_TIMEOUT_MS));
        assertTrue(ws.isPongOverdue(), "a ping outstanding for exactly PONG_TIMEOUT_MS must count as overdue");
    }

    @Test
    void isPongOverdueFalseWhenNoPingIsOutstanding() {
        Websocket ws = newConnectedWebsocket();
        assertFalse(ws.isPongOverdue(), "no ping sent yet - nothing can be overdue");
    }

    @Test
    void onConnectSetsTheIdleTimeoutOnTheSession() {
        Session session = mock(Session.class);
        Websocket ws = new WebsocketMock(new AccountHandlerMock(), mock(HttpClient.class), new AccountConfiguration(),
                mock(LocaleProvider.class), new VolatileStorageService().getStorage(""));

        ws.onConnect(session);

        verify(session).setIdleTimeout(Duration.ofMillis(Websocket.WS_IDLE_TIMEOUT_MS));
    }

    private Websocket newIdleWebsocket() {
        return new WebsocketMock(new AccountHandlerMock(), mock(HttpClient.class), new AccountConfiguration(),
                mock(LocaleProvider.class), new VolatileStorageService().getStorage(""));
    }

    @Test
    void whenTheCurrentConnectAttemptFailsThenTheStateLeavesStarted() {
        Websocket ws = newIdleWebsocket();
        WebSocketClient attempt = mock(WebSocketClient.class);
        ws.webSocketClient = attempt;
        ws.state = Websocket.WebsocketState.STARTED;

        ws.onConnectFailed(attempt, new TimeoutException("Total timeout 30000 ms elapsed"));

        // Asynchronous cleanup may already have advanced DISCONNECTED to STOPPED.
        Websocket.WebsocketState state = ws.state;
        assertTrue(state == Websocket.WebsocketState.DISCONNECTED || state == Websocket.WebsocketState.STOPPED,
                () -> "Expected DISCONNECTED or STOPPED after a failed connect, got " + state);
    }

    @Test
    void whenAPreviousConnectAttemptFailsThenTheCurrentAttemptIsKept() {
        Websocket ws = newIdleWebsocket();
        WebSocketClient previous = mock(WebSocketClient.class);
        WebSocketClient current = mock(WebSocketClient.class);
        ws.webSocketClient = current;
        ws.state = Websocket.WebsocketState.STARTED;

        ws.onConnectFailed(previous, new TimeoutException("Total timeout 30000 ms elapsed"));

        assertEquals(Websocket.WebsocketState.STARTED, ws.state, "a stale failure must not end the current attempt");
        assertEquals(current, ws.webSocketClient, "a stale failure must not drop the current client");
    }

    private static final String PIN = "1234";

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenACommandWithThePinIsSentThenNoLogLineContainsThePin(boolean writeSucceeds) {
        Session session = mock(Session.class);
        doAnswer(invocation -> {
            Callback callback = invocation.getArgument(1);
            if (writeSucceeds) {
                callback.succeed();
            } else {
                callback.fail(new IOException("write failed in test"));
            }
            return null;
        }).when(session).sendBinary(any(ByteBuffer.class), any(Callback.class));
        Websocket ws = new WebsocketMock(new AccountHandlerMock(), mock(HttpClient.class), new AccountConfiguration(),
                mock(LocaleProvider.class), new VolatileStorageService().getStorage(""));
        ws.websocketDispose(false);
        ws.websocketKeepAlive(true);
        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        Level originalLevel = loggerContext.getLogger(Websocket.class).getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        loggerContext.getLogger(Websocket.class).addAppender(appender);
        loggerContext.getLogger(Websocket.class).setLevel(Level.TRACE);
        try {
            ws.onConnect(session);
            ClientMessage command = ClientMessage.newBuilder().setCommandRequest(CommandRequest.newBuilder()
                    .setRequestId("req-pin").setDoorsUnlock(DoorsUnlock.newBuilder().setPin(PIN))).build();

            ws.websocketAddCommand(command, writableListener());

            // the snapshot waits for every log line of the send path, the trace after the write comes last
            awaitLogMessage(appender, message -> message.startsWith("Send Message ") && message.endsWith(" done"));
            if (!writeSucceeds) {
                awaitLogMessage(appender, message -> message.startsWith("Error sending message "));
            }
            for (String message : messages(appender)) {
                assertFalse(message.contains(PIN), message);
            }
            assertTrue(messages(appender).stream().anyMatch(message -> message.contains("req-pin")),
                    "the command is still logged");
        } finally {
            ws.websocketDispose(true);
            loggerContext.getLogger(Websocket.class).detachAppender(appender);
            loggerContext.getLogger(Websocket.class).setLevel(originalLevel);
        }
    }

    /**
     * Websocket that records how the force update reaches the command queue and the start of a connection. The start
     * fails at the token, so no network is touched.
     */
    private static class RecordingWebsocket extends WebsocketMock {
        final AtomicInteger addCommandCount = new AtomicInteger();
        final AtomicInteger startAttempts = new AtomicInteger();

        RecordingWebsocket() {
            super(new AccountHandlerMock(), mock(HttpClient.class), new AccountConfiguration(),
                    mock(LocaleProvider.class), new VolatileStorageService().getStorage(""));
        }

        @Override
        void enqueueCommand(ClientMessage command, CommandWriteListener listener, @Nullable Session refreshSession) {
            addCommandCount.incrementAndGet();
            super.enqueueCommand(command, listener, refreshSession);
        }

        @Override
        protected synchronized String getToken() {
            startAttempts.incrementAndGet();
            throw new IllegalStateException("no token in test");
        }
    }

    /**
     * Session mock that records every written message. While {@code gate} is closed, {@code sendPing} blocks, which
     * holds the first refresh cycle that {@code onConnect} submits and with it the sequential scheduler.
     */
    private static Session recordingSession(List<ClientMessage> written, @Nullable CountDownLatch entered,
            @Nullable CountDownLatch gate) {
        Session session = mock(Session.class);
        doAnswer(invocation -> {
            ByteBuffer buffer = invocation.getArgument(0);
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            written.add(ClientMessage.parseFrom(bytes));
            Callback callback = invocation.getArgument(1);
            callback.succeed();
            return null;
        }).when(session).sendBinary(any(ByteBuffer.class), any(Callback.class));
        doAnswer(invocation -> {
            if (entered != null) {
                entered.countDown();
            }
            if (gate != null) {
                gate.await(10, TimeUnit.SECONDS);
            }
            return null;
        }).when(session).sendPing(any(ByteBuffer.class), any(Callback.class));
        return session;
    }

    private static RecordingWebsocket newOpenRecordingWebsocket(Session session) {
        RecordingWebsocket ws = new RecordingWebsocket();
        ws.websocketDispose(false);
        // no idle close while a test runs
        ws.websocketKeepAlive(true);
        ws.onConnect(session);
        return ws;
    }

    private static void await(BooleanSupplier condition, String failure) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail(failure);
            }
            LockSupport.parkNanos(1_000_000L);
        }
    }

    private static void awaitEntered(CountDownLatch entered) throws InterruptedException {
        assertTrue(entered.await(10, TimeUnit.SECONDS), "the first refresh cycle must reach sendPing");
    }

    private static final String VIN = "WDB1230011ANONYMIZ";

    @Test
    void openConnectionRefreshRequestIsWritten() {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        Session session = recordingSession(written, null, null);
        RecordingWebsocket ws = newOpenRecordingWebsocket(session);
        try {
            // three calls give three requests, each written once, in call order (no deduplication)
            ws.websocketForceUpdate(VIN);
            ws.websocketForceUpdate(VIN);
            ws.websocketForceUpdate(VIN);

            await(() -> written.size() >= 3, "three refresh requests must be written");
            assertEquals(3, written.size());
            for (ClientMessage message : written) {
                assertTrue(message.hasRefreshVehicleStatus(), "the request is a refresh_vehicle_status message");
                assertEquals(VIN, message.getRefreshVehicleStatus().getFinOrVin());
            }
            verify(session, never()).close(anyInt(), anyString(), any(Callback.class));
        } finally {
            ws.websocketDispose(true);
        }
    }

    @Test
    void decisionRunsOnTheSchedulerAndKeepsTheQueueOrder() throws InterruptedException {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        RecordingWebsocket ws = newOpenRecordingWebsocket(recordingSession(written, entered, gate));
        try {
            awaitEntered(entered);
            ws.websocketAddCommand(ClientMessage.newBuilder()
                    .setCommandRequest(
                            CommandRequest.newBuilder().setRequestId("C1").setDoorsUnlock(DoorsUnlock.newBuilder()))
                    .build(), writableListener());
            int commandsQueued = ws.addCommandCount.get();

            ws.websocketForceUpdate(VIN);

            // the call returned while the scheduler is held: no decision yet, nothing written
            assertEquals(commandsQueued, ws.addCommandCount.get(), "the decision must not run on the caller thread");
            assertTrue(written.isEmpty());

            gate.countDown();
            await(() -> written.size() >= 2, "the command and the request must be written");
            assertTrue(written.get(0).hasCommandRequest(), "the earlier queued command is written first");
            assertTrue(written.get(1).hasRefreshVehicleStatus(), "the request follows in queue order");
            assertEquals(2, written.size());
        } finally {
            gate.countDown();
            ws.websocketDispose(true);
        }
    }

    @ParameterizedTest
    @CsvSource({ "STOPPED,true", "DISCONNECTED,true", "STARTED,false" })
    void stoppedClosedOrOpeningConnection(Websocket.WebsocketState state, boolean startsConnection) {
        RecordingWebsocket ws = new RecordingWebsocket();
        ws.websocketDispose(false);
        ws.state = state;
        if (state == Websocket.WebsocketState.STARTED) {
            // an attempt is in progress, start() leaves it alone
            ws.webSocketClient = mock(WebSocketClient.class);
        }
        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        Level originalLevel = loggerContext.getLogger(Websocket.class).getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        loggerContext.getLogger(Websocket.class).addAppender(appender);
        loggerContext.getLogger(Websocket.class).setLevel(Level.TRACE);
        try {
            ws.websocketForceUpdate(VIN);

            // exactly the regular refresh: it reports that the connection needs to be started
            awaitLogMessage(appender,
                    message -> message.equals("Refresh: Websocket needs to be started - state " + state));
            if (startsConnection) {
                await(() -> ws.startAttempts.get() >= 1, "the connection start must be attempted");
            }
            assertEquals(0, ws.addCommandCount.get(), "no refresh request is queued when the connection is not open");
        } finally {
            ws.websocketDispose(true);
            loggerContext.getLogger(Websocket.class).detachAppender(appender);
            loggerContext.getLogger(Websocket.class).setLevel(originalLevel);
        }
    }

    @Test
    void bindingIsDisposed() throws InterruptedException {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        Session session = recordingSession(written, entered, gate);
        RecordingWebsocket ws = newOpenRecordingWebsocket(session);
        try {
            awaitEntered(entered);
            ws.websocketForceUpdate(VIN);
            ws.websocketDispose(true);

            gate.countDown();
            // the stop task of the dispose runs after the decision
            verify(session, timeout(10_000).atLeastOnce()).close(eq(StatusCode.NORMAL), anyString(),
                    any(Callback.class));
            assertEquals(0, ws.addCommandCount.get(), "a disposed binding must not queue a request");
            assertEquals(0, ws.startAttempts.get(), "a disposed binding must not start a connection");
            assertTrue(written.isEmpty());
        } finally {
            gate.countDown();
            ws.websocketDispose(true);
        }
    }

    @Test
    void disposeBetweenTheDecisionAndTheWrite() throws InterruptedException {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        Session session = recordingSession(written, entered, gate);
        RecordingWebsocket ws = newOpenRecordingWebsocket(session);
        try {
            awaitEntered(entered);
            // the decision on the held scheduler: request queued, its refresh cycle submitted behind the held one
            ws.doForceUpdate(VIN);
            assertEquals(1, ws.addCommandCount.get());

            ws.websocketDispose(true);
            gate.countDown();

            verify(session, timeout(10_000).atLeastOnce()).close(eq(StatusCode.NORMAL), anyString(),
                    any(Callback.class));
            assertTrue(written.isEmpty(), "nothing is written after the dispose");
            assertEquals(0, ws.startAttempts.get(), "no connection attempt after the dispose");
        } finally {
            gate.countDown();
            ws.websocketDispose(true);
        }
    }

    @Test
    void sessionClosesByErrorBeforeTheWrite() throws InterruptedException {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        RecordingWebsocket ws = newOpenRecordingWebsocket(recordingSession(written, entered, gate));
        List<ClientMessage> writtenOnNextSession = new CopyOnWriteArrayList<>();
        Session nextSession = recordingSession(writtenOnNextSession, null, null);
        try {
            awaitEntered(entered);
            ws.doForceUpdate(VIN);
            ws.onError(new IOException("closed in test"));

            gate.countDown();
            // the refresh cycle of the request sees the closed state and starts the connection, as for any refresh
            await(() -> ws.startAttempts.get() >= 1, "the closed connection must be started again");
            assertTrue(written.isEmpty(), "nothing is written on the closed session");

            // the replacement receives full data when it connects
            ws.onConnect(nextSession);
            verify(nextSession, timeout(10_000).atLeastOnce()).sendPing(any(ByteBuffer.class), any(Callback.class));
            assertTrue(writtenOnNextSession.isEmpty(), "the refresh request belongs to the closed session");
            assertEquals(1, ws.addCommandCount.get(), "the binding queues no second request");
        } finally {
            gate.countDown();
            ws.websocketDispose(true);
        }
    }

    private static final String CLOSING_TRACE = "Refresh: Websocket is closing - connect again after the close";

    private static ListAppender<ILoggingEvent> traceAppender() {
        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        loggerContext.getLogger(Websocket.class).addAppender(appender);
        loggerContext.getLogger(Websocket.class).setLevel(Level.TRACE);
        return appender;
    }

    private static void detach(ListAppender<ILoggingEvent> appender, @Nullable Level originalLevel) {
        LoggerContext loggerContext = (LoggerContext) LoggerFactory.getILoggerFactory();
        loggerContext.getLogger(Websocket.class).detachAppender(appender);
        loggerContext.getLogger(Websocket.class).setLevel(originalLevel);
    }

    @ParameterizedTest
    @CsvSource({ "CONNECTED", "DISCONNECTED" })
    void whenAForceUpdateArrivesDuringIdleCloseThenTheNextConnectionStartsAfterCleanup(
            Websocket.WebsocketState closeState) throws InterruptedException {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        Session session = recordingSession(written, entered, gate);
        RecordingWebsocket ws = new RecordingWebsocket();
        Level originalLevel = ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Websocket.class).getLevel();
        ListAppender<ILoggingEvent> appender = traceAppender();
        try {
            ws.websocketDispose(false);
            // the run time is over, so the refresh cycle that onConnect submits closes the session
            ws.onConnect(session);
            awaitEntered(entered);

            gate.countDown();
            verify(session, timeout(10_000)).close(eq(StatusCode.NORMAL), anyString(), any(Callback.class));
            // Model the state already published by the close callback before it submits cleanup.
            ws.state = closeState;
            ws.websocketForceUpdate(VIN);
            assertTrue(written.isEmpty(), "the request must not go to the session that closes");
            awaitLogMessage(appender, CLOSING_TRACE::equals);
            assertEquals(0, ws.startAttempts.get(), "no connection starts before the close is reported");

            // Let the real callback publish DISCONNECTED and submit cleanup.
            ws.state = Websocket.WebsocketState.CONNECTED;
            ws.onDisconnect(session, StatusCode.NORMAL, "Client shutdown");

            await(() -> ws.startAttempts.get() >= 1, "the cleanup of the closed session must start the next one");
            assertTrue(written.isEmpty(), "nothing is written to the closed session");
            assertEquals(0, ws.addCommandCount.get(), "the next connection sends the full data without a request");
            verify(session, times(1)).close(anyInt(), anyString(), any(Callback.class));
        } finally {
            gate.countDown();
            ws.websocketDispose(true);
            detach(appender, originalLevel);
        }
    }

    @Test
    void whenThePeerDoesNotAnswerAnIdleCloseThenTheSessionIsAbortedAndReplaced() {
        Session session = mock(Session.class);
        RecordingWebsocket ws = new RecordingWebsocket();
        doAnswer(invocation -> {
            ws.onDisconnect(session, StatusCode.NO_CLOSE, "Aborted in test");
            return null;
        }).when(session).disconnect();
        try {
            ws.websocketDispose(false);
            ws.onConnect(session);
            verify(session, timeout(10_000)).close(eq(StatusCode.NORMAL), anyString(), any(Callback.class));

            ws.websocketForceUpdate(VIN);

            verify(session, timeout(15_000)).disconnect();
            await(() -> ws.startAttempts.get() == 1, "aborting the idle close must let the refresh reconnect");
        } finally {
            ws.websocketDispose(true);
        }
    }

    @Test
    void whenACommandArrivesWhileTheIdleCloseIsUnderwayThenItIsWrittenOnTheNextSession() {
        List<ClientMessage> written = new CopyOnWriteArrayList<>();
        Session session = recordingSession(written, null, null);
        List<ClientMessage> writtenOnNextSession = new CopyOnWriteArrayList<>();
        Session nextSession = recordingSession(writtenOnNextSession, null, null);
        RecordingWebsocket ws = new RecordingWebsocket();
        Level originalLevel = ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Websocket.class).getLevel();
        ListAppender<ILoggingEvent> appender = traceAppender();
        try {
            ws.websocketDispose(false);
            ws.onConnect(session);
            verify(session, timeout(10_000)).close(eq(StatusCode.NORMAL), anyString(), any(Callback.class));

            ws.websocketAddCommand(ClientMessage.newBuilder()
                    .setCommandRequest(
                            CommandRequest.newBuilder().setRequestId("C1").setDoorsUnlock(DoorsUnlock.newBuilder()))
                    .build(), writableListener());
            awaitLogMessage(appender, CLOSING_TRACE::equals);
            ws.onDisconnect(session, StatusCode.NORMAL, "Client shutdown");
            await(() -> ws.startAttempts.get() >= 1, "the cleanup of the closed session must start the next one");
            ws.onConnect(nextSession);

            await(() -> !writtenOnNextSession.isEmpty(), "the command must be written on the next session");
            assertTrue(written.isEmpty(), "the command must not go to the session that closes");
            assertEquals("C1", writtenOnNextSession.get(0).getCommandRequest().getRequestId());
        } finally {
            ws.websocketDispose(true);
            detach(appender, originalLevel);
        }
    }

    @Test
    void roundTripOfTheMessages() throws IOException {
        ClientMessage request = ClientMessage.newBuilder()
                .setRefreshVehicleStatus(RefreshVehicleStatus.newBuilder().setFinOrVin(VIN)).build();
        ClientMessage acknowledge = ClientMessage.newBuilder().setAcknowledgeRefreshVehicleStatusUpdates(
                AcknowledgeRefreshVehicleStatusUpdates.newBuilder().setSequenceNumber(7)).build();

        ClientMessage parsedRequest = ClientMessage.parseFrom(request.toByteArray());
        ClientMessage parsedAcknowledge = ClientMessage.parseFrom(acknowledge.toByteArray());

        assertEquals(ClientMessage.MsgCase.REFRESH_VEHICLE_STATUS, parsedRequest.getMsgCase());
        assertEquals(VIN, parsedRequest.getRefreshVehicleStatus().getFinOrVin());
        assertEquals(ClientMessage.MsgCase.ACKNOWLEDGE_REFRESH_VEHICLE_STATUS_UPDATES, parsedAcknowledge.getMsgCase());
        assertEquals(7, parsedAcknowledge.getAcknowledgeRefreshVehicleStatusUpdates().getSequenceNumber());

        PushMessage answer = PushMessage.newBuilder().setRefreshVehicleStatusUpdate(RefreshVehicleStatusUpdate
                .newBuilder().setSequenceNumber(8).setSequenceNumberOfVepUpdate(5).setStateValue(9)).build();
        PushMessage parsedAnswer = PushMessage.parseFrom(answer.toByteArray());
        assertEquals(PushMessage.MsgCase.REFRESH_VEHICLE_STATUS_UPDATE, parsedAnswer.getMsgCase());
        assertEquals(8, parsedAnswer.getRefreshVehicleStatusUpdate().getSequenceNumber());
        assertEquals(5, parsedAnswer.getRefreshVehicleStatusUpdate().getSequenceNumberOfVepUpdate());
        assertEquals(RefreshVehicleStatusUpdateState.UNRECOGNIZED,
                parsedAnswer.getRefreshVehicleStatusUpdate().getState());
        assertEquals(9, parsedAnswer.getRefreshVehicleStatusUpdate().getStateValue());
        assertEquals(26, PushMessage.REFRESH_VEHICLE_STATUS_UPDATE_FIELD_NUMBER);
        assertEquals(29, ClientMessage.REFRESH_VEHICLE_STATUS_FIELD_NUMBER);
        assertEquals(31, ClientMessage.ACKNOWLEDGE_REFRESH_VEHICLE_STATUS_UPDATES_FIELD_NUMBER);
    }

    private static List<String> messages(ListAppender<ILoggingEvent> appender) {
        // AppenderBase appends while holding the appender monitor
        synchronized (appender) {
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }
    }

    private static void awaitLogMessage(ListAppender<ILoggingEvent> appender, Predicate<String> expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (messages(appender).stream().noneMatch(expected)) {
            if (System.nanoTime() > deadline) {
                fail("Expected log message not seen");
            }
            LockSupport.parkNanos(1_000_000L);
        }
    }

    private static Session sessionThatCompletes(@Nullable Throwable failure) {
        Session session = mock(Session.class);
        doAnswer(invocation -> {
            Callback callback = invocation.getArgument(1);
            if (failure == null) {
                callback.succeed();
            } else {
                callback.fail(failure);
            }
            return null;
        }).when(session).sendBinary(any(ByteBuffer.class), any(Callback.class));
        return session;
    }

    private static CommandWriteListener writableListener() {
        CommandWriteListener listener = mock(CommandWriteListener.class);
        when(listener.beforeWrite()).thenReturn(true);
        return listener;
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenWriteCompletesThenListenerIsToldOnceWhetherTheMessageWasWritten(boolean succeeds) {
        Websocket ws = newIdleWebsocket();
        ws.onConnect(sessionThatCompletes(succeeds ? null : new IllegalStateException("write failed in test")));
        CommandWriteListener listener = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        assertTrue(ws.sendMessage(), "message handed to the session");
        assertFalse(ws.sendMessage(), "queue is empty");

        verify(listener, times(succeeds ? 1 : 0)).onWritten();
        verify(listener, times(succeeds ? 0 : 1)).onNotWritten();
    }

    @Test
    void whenListenerRefusesTheWriteThenItIsDroppedWithoutCallbacksAndTheNextMessageIsWrittenInTheSameCall() {
        Websocket ws = newIdleWebsocket();
        Session session = sessionThatCompletes(null);
        ws.onConnect(session);
        CommandWriteListener refusing = mock(CommandWriteListener.class);
        CommandWriteListener writable = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), refusing);
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), writable);

        assertTrue(ws.sendMessage(), "second message submitted");

        verify(session, times(1)).sendBinary(any(ByteBuffer.class), any(Callback.class));
        verify(writable, times(1)).onWritten();
        verify(refusing, never()).onWritten();
        verify(refusing, never()).onNotWritten();
    }

    @Test
    void whenTheConnectionOpensAfterTheListenerExpiredThenTheMessageIsNotWritten() {
        Websocket ws = newIdleWebsocket();
        AtomicBoolean expired = new AtomicBoolean(false);
        CommandWriteListener listener = mock(CommandWriteListener.class);
        when(listener.beforeWrite()).thenAnswer(invocation -> !expired.get());
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);
        expired.set(true);
        Session session = sessionThatCompletes(null);

        ws.onConnect(session);

        assertFalse(ws.sendMessage(), "nothing submitted after the reconnect");
        verify(session, never()).sendBinary(any(ByteBuffer.class), any(Callback.class));
    }

    @Test
    void whenADiscardedCommandIsQueuedThenTheRefreshDropsIt() {
        Websocket ws = newIdleWebsocket();
        CommandWriteListener discarded = mock(CommandWriteListener.class);
        when(discarded.isDiscarded()).thenReturn(true);
        CommandWriteListener writable = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), discarded);
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), writable);

        // the refresh that a new command requests checks the queue, also without a connection
        verify(discarded, timeout(5000).atLeastOnce()).isDiscarded();
        ws.onConnect(sessionThatCompletes(null));

        assertTrue(ws.sendMessage(), "the next command is written");
        verify(discarded, never()).beforeWrite();
    }
}
