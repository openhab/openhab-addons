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
package org.openhab.binding.mercedesme.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.config.AccountConfiguration;
import org.openhab.binding.mercedesme.internal.handler.AccountHandlerMock;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.test.storage.VolatileStorageService;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.DoorsUnlock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.daimler.mbcarkit.proto.Client.ClientMessage;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.google.protobuf.ByteString;

/**
 * {@link WebsocketTest} regression tests for the missed-pong watchdog: a still-outstanding ping must not have
 * its timestamp reset by a later {@code doRefresh()} tick, and the {@code PONG_TIMEOUT_MS} boundary itself
 * counts as overdue.
 *
 * @author Bernd Weymann - Initial contribution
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

    /** A websocket that was not started: {@code disposed} is true, so the asynchronous refresh never polls. */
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

        assertEquals(Websocket.WebsocketState.DISCONNECTED, ws.state,
                "a failed connect must end the STARTED state so the next refresh can connect again");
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

    @Test
    void whenWriteSucceedsThenListenerIsToldOnceAndTheMessageIsPolled() {
        Websocket ws = newIdleWebsocket();
        ws.onConnect(sessionThatCompletes(null));
        CommandWriteListener listener = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        assertTrue(ws.sendMessage(), "message submitted");
        assertFalse(ws.sendMessage(), "queue is empty");

        verify(listener, times(1)).beforeWrite();
        verify(listener, times(1)).onWritten();
        ignoreDiscardChecks(listener);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void whenWriteFailsAsynchronouslyThenListenerIsToldNotWrittenOnce() {
        Websocket ws = newIdleWebsocket();
        ws.onConnect(sessionThatCompletes(new IllegalStateException("write failed in test")));
        CommandWriteListener listener = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        assertTrue(ws.sendMessage(), "message handed to the session");
        assertFalse(ws.sendMessage(), "queue is empty");

        verify(listener, times(1)).beforeWrite();
        verify(listener, times(1)).onNotWritten();
        ignoreDiscardChecks(listener);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void whenThereIsNoSessionThenListenerIsToldNotWrittenAndTheMessageIsDropped() {
        Websocket ws = newIdleWebsocket();
        CommandWriteListener listener = writableListener();
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        assertFalse(ws.sendMessage(), "nothing submitted");
        assertFalse(ws.sendMessage(), "queue is empty");

        verify(listener, times(1)).beforeWrite();
        verify(listener, times(1)).onNotWritten();
        ignoreDiscardChecks(listener);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void whenTwoCommandsAreQueuedThenEachListenerBelongsToItsOwnMessageInQueueOrder() {
        Websocket ws = newIdleWebsocket();
        Session session = mock(Session.class);
        List<ByteBuffer> buffers = new ArrayList<>();
        doAnswer(invocation -> {
            buffers.add(invocation.getArgument(0));
            Callback callback = invocation.getArgument(1);
            if (buffers.size() == 1) {
                callback.succeed();
            } else {
                callback.fail(new IllegalStateException("write failed in test"));
            }
            return null;
        }).when(session).sendBinary(any(ByteBuffer.class), any(Callback.class));
        ws.onConnect(session);
        CommandWriteListener first = writableListener();
        CommandWriteListener second = writableListener();
        ClientMessage firstMessage = commandMessage("first");
        ClientMessage secondMessage = commandMessage("second");
        ws.websocketAddCommand(firstMessage, first);
        ws.websocketAddCommand(secondMessage, second);

        assertTrue(ws.sendMessage(), "first message submitted");
        verify(first, times(1)).beforeWrite();
        verify(first, times(1)).onWritten();
        ignoreDiscardChecks(second);
        verifyNoMoreInteractions(second);
        assertTrue(ws.sendMessage(), "second message submitted");

        verify(second, times(1)).beforeWrite();
        verify(second, times(1)).onNotWritten();
        ignoreDiscardChecks(first, second);
        verifyNoMoreInteractions(first, second);
        assertEquals(List.of(firstMessage.toByteString(), secondMessage.toByteString()),
                buffers.stream().map(ByteString::copyFrom).toList(), "messages written in queue order");
    }

    private static ClientMessage commandMessage(String requestId) {
        return ClientMessage.newBuilder().setCommandRequest(CommandRequest.newBuilder().setRequestId(requestId))
                .build();
    }

    @Test
    void whenTheMessageStaysQueuedThenListenerIsNotCalled() {
        Websocket ws = newIdleWebsocket();
        ws.onConnect(sessionThatCompletes(null));
        CommandWriteListener listener = mock(CommandWriteListener.class);

        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        ignoreDiscardChecks(listener);

        verifyNoMoreInteractions(listener);
    }

    /** The queue may ask a listener whether its message is discarded at any time; these tests check the rest. */
    private static void ignoreDiscardChecks(CommandWriteListener... listeners) {
        for (CommandWriteListener listener : listeners) {
            verify(listener, atLeast(0)).isDiscarded();
        }
    }

    private static CommandWriteListener writableListener() {
        CommandWriteListener listener = mock(CommandWriteListener.class);
        when(listener.beforeWrite()).thenReturn(true);
        return listener;
    }

    @Test
    void whenListenerRefusesTheWriteThenTheMessageIsDroppedWithoutFurtherCallbacks() {
        Websocket ws = newIdleWebsocket();
        Session session = sessionThatCompletes(null);
        ws.onConnect(session);
        CommandWriteListener listener = mock(CommandWriteListener.class);
        ws.websocketAddCommand(ClientMessage.getDefaultInstance(), listener);

        assertFalse(ws.sendMessage(), "nothing submitted");
        assertFalse(ws.sendMessage(), "queue is empty");

        verify(session, never()).sendBinary(any(ByteBuffer.class), any(Callback.class));
        verify(listener, times(1)).beforeWrite();
        ignoreDiscardChecks(listener);
        verifyNoMoreInteractions(listener);
    }

    @Test
    void whenARefusedMessageIsQueuedFirstThenTheNextMessageIsWrittenInTheSameCall() {
        Websocket ws = newIdleWebsocket();
        Session session = mock(Session.class);
        List<ByteBuffer> buffers = new ArrayList<>();
        doAnswer(invocation -> {
            buffers.add(invocation.getArgument(0));
            Callback callback = invocation.getArgument(1);
            callback.succeed();
            return null;
        }).when(session).sendBinary(any(ByteBuffer.class), any(Callback.class));
        ws.onConnect(session);
        CommandWriteListener refusing = mock(CommandWriteListener.class);
        CommandWriteListener writable = writableListener();
        ClientMessage secondMessage = commandMessage("second");
        ws.websocketAddCommand(commandMessage("first"), refusing);
        ws.websocketAddCommand(secondMessage, writable);

        assertTrue(ws.sendMessage(), "second message submitted");

        assertEquals(List.of(secondMessage.toByteString()), buffers.stream().map(ByteString::copyFrom).toList(),
                "only the second message is written");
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
        boolean submitted = ws.sendMessage();

        assertFalse(submitted, "nothing submitted after the reconnect");
        verify(session, never()).sendBinary(any(ByteBuffer.class), any(Callback.class));
        verify(listener, never()).onWritten();
        verify(listener, never()).onNotWritten();
    }

    @Test
    void whenADiscardedCommandIsQueuedThenTheRefreshDropsIt() {
        Websocket ws = newIdleWebsocket();
        CommandWriteListener discarded = mock(CommandWriteListener.class);
        when(discarded.isDiscarded()).thenReturn(true);
        CommandWriteListener writable = writableListener();
        ws.websocketAddCommand(commandMessage("discarded"), discarded);
        ws.websocketAddCommand(commandMessage("next"), writable);

        // the refresh that a new command requests checks the queue, also without a connection
        verify(discarded, timeout(5000).atLeastOnce()).isDiscarded();
        ws.onConnect(sessionThatCompletes(null));

        assertTrue(ws.sendMessage(), "the next command is written");
        verify(writable, times(1)).onWritten();
        verify(discarded, never()).beforeWrite();
        assertFalse(ws.sendMessage(), "nothing else is queued");
    }
}
