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
package org.openhab.binding.amazonechocontrol.internal.push;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http2.ErrorCode;
import org.eclipse.jetty.http2.api.Session;
import org.eclipse.jetty.http2.api.Stream;
import org.eclipse.jetty.http2.client.HTTP2Client;
import org.eclipse.jetty.http2.frames.GoAwayFrame;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Promise;
import org.eclipse.jetty.util.ssl.SslContextFactory.Client;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.amazonechocontrol.internal.push.PushConnection.State;

import com.google.gson.Gson;

/**
 * The {@link PushConnectionTest} contains tests for replacing a push session that the server ends or is about to close
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito's matchers carry no null annotations
public class PushConnectionTest {
    private static final String REASON = "stream ended";
    private static final GoAwayFrame GO_AWAY = new GoAwayFrame(1, ErrorCode.NO_ERROR.code, null);

    private static final Duration INTERVAL = Duration.ofSeconds(50);

    private final HTTP2Client http2Client = mock(HTTP2Client.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final Session session = mock(Session.class);
    private final Stream stream = mock(Stream.class);
    private final AtomicLong nanoClock = new AtomicLong();

    @Test
    public void goAwayClosesAnOldSessionRightAway() {
        PushConnection connection = openConnection();
        advanceClock(INTERVAL);

        receiveGoAway(connection);
        ScheduledClose scheduledClose = scheduledClose();
        scheduledClose.task.run();

        assertThat(scheduledClose.delay, is(Duration.ZERO));
        assertClosed(connection);
    }

    @Test
    public void goAwayClosesAYoungSessionAfterTheInterval() {
        PushConnection connection = openConnection();
        advanceClock(Duration.ofSeconds(20));

        receiveGoAway(connection);
        ScheduledClose scheduledClose = scheduledClose();

        assertThat(scheduledClose.delay, is(Duration.ofSeconds(30)));
        assertThat(connection.getState(), is(State.CONNECTED));
        scheduledClose.task.run();
        assertClosed(connection);
    }

    @Test
    public void closingBeforeTheIntervalCancelsTheScheduledClose() {
        ScheduledFuture<?> scheduledClose = mock(ScheduledFuture.class);
        doReturn(scheduledClose).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        PushConnection connection = openConnection();
        receiveGoAway(connection);

        connection.close();

        assertClosed(connection);
        verify(scheduledClose).cancel(false);
    }

    @Test
    public void lateEventsOfAReplacedSessionLeaveTheNewOneAlone() {
        PushConnection connection = openConnection();
        receiveGoAway(connection);
        connection.close();
        Session newSession = mock(Session.class);
        answerConnectWith(newSession);
        connection.open("amazon.de", "token");

        receiveGoAway(connection);
        scheduledClose().task.run();
        connection.onStreamEnded(session.hashCode(), REASON);
        connection.onSessionFailed(session.hashCode(), REASON);
        connection.onSessionClosed(session.hashCode());

        assertThat(connection.getState(), is(State.CONNECTED));
        verify(newSession, never()).close(anyInt(), any(), any());
    }

    @Test
    public void aLostSessionKeepsItsCauseWhenJettyThenClosesTheStream() {
        PushConnection connection = openConnection();

        new PushSessionHandler(connection).onFailure(session, new ClosedChannelException(), Callback.NOOP);
        connection.onStreamEnded(session.hashCode(), "stream closed");
        connection.onSessionClosed(session.hashCode());

        assertClosed(connection);
        assertThat(connection.getFailure(), is("java.nio.channels.ClosedChannelException"));
    }

    @Test
    public void anEndedStreamIsReplacedRightAway() {
        PushConnection connection = openConnection();
        advanceClock(INTERVAL);

        connection.onStreamEnded(session.hashCode(), REASON);

        assertClosed(connection);
        reopen(connection, State.CONNECTED);
    }

    @Test
    public void thePauseAfterEarlyEndsDoublesUpToTenMinutes() {
        PushConnection connection = openConnection();

        for (int pauseSeconds : new int[] { 50, 100, 200, 400, 600, 600 }) {
            connection.onStreamEnded(session.hashCode(), REASON);
            advanceClock(Duration.ofSeconds(pauseSeconds - 1));
            reopen(connection, State.CLOSED);
            advanceClock(Duration.ofSeconds(1));
            reopen(connection, State.CONNECTED);
        }
    }

    @Test
    public void aLateEndResetsThePause() {
        PushConnection connection = openConnection();
        connection.onStreamEnded(session.hashCode(), REASON);
        advanceClock(INTERVAL);
        reopen(connection, State.CONNECTED);
        advanceClock(INTERVAL);

        connection.onStreamEnded(session.hashCode(), REASON);

        reopen(connection, State.CONNECTED);
    }

    @Test
    public void aSessionThatClosesEarlyIsNotReplacedRightAway() {
        PushConnection connection = openConnection();

        connection.onSessionClosed(session.hashCode());

        reopen(connection, State.CLOSED);
    }

    @Test
    public void anUnansweredPingOnANewConnectionIsAnEarlyEnd() {
        PushConnection connection = openConnection();

        connection.sendPing();
        timeouts().getLast().run();

        assertClosed(connection);
        reopen(connection, State.CLOSED);
    }

    @Test
    public void aPingLeavesASessionWithGoAwayToItsScheduledClose() {
        PushConnection connection = openConnection();
        receiveGoAway(connection);

        connection.sendPing();

        assertThat(connection.getState(), is(State.CONNECTED));
        assertThat(connection.getFailure(), is(nullValue()));
        scheduledClose().task.run();
        assertClosed(connection);
    }

    @Test
    public void closingEndsThePauseAfterAnEarlyEnd() {
        PushConnection connection = openConnection();
        connection.onStreamEnded(session.hashCode(), REASON);

        connection.close();

        reopen(connection, State.CONNECTED);
    }

    @Test
    public void aStreamThatFailsToOpenLeavesTheConnectionClosed() {
        PushConnection connection = createConnection();
        answerConnectWith(session);
        doAnswer(invocation -> {
            invocation.<Promise<Stream>> getArgument(1).failed(new IOException("no stream"));
            return null;
        }).when(session).newStream(any(), any(), any());

        reopen(connection, State.CLOSED);

        verify(session).close(anyInt(), any(), any());
    }

    @Test
    public void aStreamThatEndsWhileOpeningLeavesTheConnectionClosed() {
        PushConnection connection = createConnection();
        answerConnectWith(session);
        doAnswer(invocation -> {
            connection.onStreamEnded(session.hashCode(), REASON);
            invocation.<Promise<Stream>> getArgument(1).succeeded(stream);
            return null;
        }).when(session).newStream(any(), any(), any());

        reopen(connection, State.CLOSED);

        assertClosed(connection);
    }

    @Test
    public void everyFailedConnectIsRetriedAfterTheSamePause() {
        PushConnection connection = createConnection();
        doAnswer(invocation -> {
            invocation.<Promise<Session>> getArgument(3).failed(new UnresolvedAddressException());
            return null;
        }).when(http2Client).connect(nullable(Client.class), any(), any(), any());

        for (int attempts = 1; attempts <= 3; attempts++) {
            reopen(connection, State.CLOSED);
            reopen(connection, State.CLOSED);
            verify(http2Client, times(attempts)).connect(nullable(Client.class), any(), any(), any());
            advanceClock(INTERVAL);
        }
    }

    @Test
    public void aLateFailureOfAnAbandonedConnectLeavesTheNewSessionAlone() {
        PushConnection connection = createConnection();
        Promise<Session> abandonedConnect = startConnect(connection);
        connection.close();
        answerConnectWith(session);
        reopen(connection, State.CONNECTED);

        abandonedConnect.failed(new IOException("no session"));

        assertThat(connection.getState(), is(State.CONNECTED));
        verify(session, never()).close(anyInt(), any(), any());
    }

    @Test
    public void aSessionOfAnAbandonedConnectIsClosed() {
        PushConnection connection = createConnection();
        Promise<Session> abandonedConnect = startConnect(connection);
        connection.close();

        abandonedConnect.succeeded(session);

        assertThat(connection.getState(), is(State.CLOSED));
        verify(session).close(anyInt(), any(), any());
        verify(session, never()).newStream(any(), any(), any());
    }

    @Test
    public void aSessionThatOpensAfterTheTimeoutIsClosed() {
        PushConnection connection = createConnection();
        Promise<Session> lateConnect = startConnect(connection);
        timeouts().getLast().run();
        assertThat(connection.getFailure(), is("connection timeout"));

        lateConnect.succeeded(session);

        assertThat(connection.getState(), is(State.CLOSED));
        verify(session).close(anyInt(), any(), any());
        verify(session, never()).newStream(any(), any(), any());
    }

    @Test
    public void aStreamThatOpensAfterTheTimeoutIsReset() {
        PushConnection connection = createConnection();
        answerConnectWith(session);
        ArgumentCaptor<Promise<Stream>> lateStream = ArgumentCaptor.captor();
        doNothing().when(session).newStream(any(), lateStream.capture(), any());
        reopen(connection, State.CONNECTING);
        timeouts().getLast().run();
        assertThat(connection.getFailure(), is("stream timeout"));

        lateStream.getValue().succeeded(stream);

        assertClosed(connection);
    }

    @Test
    public void theTimeoutsLeaveAnOpenConnectionAlone() {
        PushConnection connection = openConnection();

        timeouts().forEach(Runnable::run);

        assertThat(connection.getState(), is(State.CONNECTED));
        verify(session, never()).close(anyInt(), any(), any());
    }

    @Test
    public void staleTimeoutsLeaveTheNextConnectAlone() {
        PushConnection connection = openConnection();
        List<Runnable> staleTimeouts = timeouts();
        connection.close();
        doNothing().when(http2Client).connect(nullable(Client.class), any(), any(), any());
        reopen(connection, State.CONNECTING);

        staleTimeouts.forEach(Runnable::run);

        assertThat(connection.getState(), is(State.CONNECTING));
    }

    @Test
    public void theCloseOfAnOldSessionKeepsThePingTimeout() {
        PushConnection connection = openConnection();
        ScheduledFuture<?> pingTimeout = mock(ScheduledFuture.class);
        doReturn(pingTimeout).when(scheduler).schedule(any(Runnable.class), anyLong(), any());
        connection.sendPing();
        verify(session).ping(any(), any());

        connection.onSessionClosed(session.hashCode() + 1);

        verify(pingTimeout, never()).cancel(anyBoolean());
    }

    @Test
    public void aFailureIsReportedUntilTheNextConnection() {
        PushConnection connection = openConnection();
        connection.onStreamEnded(session.hashCode(), REASON);
        assertThat(connection.getFailure(), is(REASON));

        advanceClock(INTERVAL);
        reopen(connection, State.CONNECTED);

        assertThat(connection.getFailure(), is(nullValue()));
    }

    @Test
    public void aConnectionThatEndsLateIsNoFailure() {
        PushConnection connection = openConnection();
        advanceClock(INTERVAL);

        connection.onStreamEnded(session.hashCode(), REASON);

        assertThat(connection.getFailure(), is(nullValue()));
    }

    @Test
    public void closingForgetsTheFailure() {
        PushConnection connection = openConnection();
        connection.onStreamEnded(session.hashCode(), REASON);

        connection.close();

        assertThat(connection.getFailure(), is(nullValue()));
    }

    private PushConnection openConnection() {
        answerConnectWith(session);
        when(session.getStreams()).thenReturn(List.of(stream));
        when(stream.getAttribute(any())).thenReturn(session);

        PushConnection connection = createConnection();
        reopen(connection, State.CONNECTED);
        return connection;
    }

    private PushConnection createConnection() {
        return new PushConnection(http2Client, new Gson(), mock(PushConnection.Listener.class), scheduler,
                nanoClock::get);
    }

    private void advanceClock(Duration duration) {
        nanoClock.addAndGet(duration.toNanos());
    }

    private void reopen(PushConnection connection, State expectedState) {
        connection.open("amazon.de", "token");
        assertThat(connection.getState(), is(expectedState));
    }

    private Promise<Session> startConnect(PushConnection connection) {
        ArgumentCaptor<Promise<Session>> promise = ArgumentCaptor.captor();
        reopen(connection, State.CONNECTING);
        verify(http2Client).connect(nullable(Client.class), any(), any(), promise.capture());
        return promise.getValue();
    }

    private void answerConnectWith(Session newSession) {
        doAnswer(invocation -> {
            invocation.<Promise<Session>> getArgument(3).succeeded(newSession);
            return null;
        }).when(http2Client).connect(nullable(Client.class), any(), any(), any());
        doAnswer(invocation -> {
            invocation.<Promise<Stream>> getArgument(1).succeeded(stream);
            return null;
        }).when(newSession).newStream(any(), any(), any());
    }

    private void receiveGoAway(PushConnection connection) {
        when(session.isClosed()).thenReturn(true);
        new PushSessionHandler(connection).onGoAway(session, GO_AWAY);
    }

    private List<Runnable> timeouts() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, atLeastOnce()).schedule(task.capture(), anyLong(), eq(TimeUnit.SECONDS));
        return task.getAllValues();
    }

    private ScheduledClose scheduledClose() {
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
        verify(scheduler).schedule(task.capture(), delay.capture(), eq(TimeUnit.NANOSECONDS));
        return new ScheduledClose(task.getValue(), Duration.ofNanos(delay.getValue()));
    }

    private void assertClosed(PushConnection connection) {
        assertThat(connection.getState(), is(State.CLOSED));
        verify(stream).reset(any(), any());
        verify(session).close(anyInt(), any(), any());
    }

    private record ScheduledClose(Runnable task, Duration delay) {
    }
}
