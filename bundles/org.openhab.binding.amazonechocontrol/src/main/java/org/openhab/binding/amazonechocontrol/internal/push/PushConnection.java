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

import static org.eclipse.jetty.http.HttpHeader.*;
import static org.eclipse.jetty.http.HttpMethod.GET;
import static org.eclipse.jetty.http.HttpVersion.HTTP_2;
import static org.openhab.binding.amazonechocontrol.internal.push.PushConnection.State.*;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpFields.Mutable;
import org.eclipse.jetty.http.HttpURI;
import org.eclipse.jetty.http.MetaData;
import org.eclipse.jetty.http2.ErrorCode;
import org.eclipse.jetty.http2.api.Session;
import org.eclipse.jetty.http2.api.Stream;
import org.eclipse.jetty.http2.client.HTTP2Client;
import org.eclipse.jetty.http2.frames.HeadersFrame;
import org.eclipse.jetty.http2.frames.PingFrame;
import org.eclipse.jetty.http2.frames.ResetFrame;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.Promise;
import org.eclipse.jetty.util.ssl.SslContextFactory.Client;
import org.openhab.binding.amazonechocontrol.internal.dto.push.PushCommandTO;
import org.openhab.binding.amazonechocontrol.internal.dto.push.PushMessageTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * The {@link PushConnection} handles the HTTP/2 push connection
 *
 * @author Jan N. Klug - Initial contribution
 */
@NonNullByDefault
public class PushConnection implements PushSessionHandler.Listener, PushStreamAdapter.Listener {
    private static final long CONNECTION_TIMEOUT = 10;
    private static final int PING_TIMEOUT = 10;
    // Amazon drops a connection one minute after announcing it, so a replacement has to come earlier
    private static final Duration MIN_RECONNECT_INTERVAL = Duration.ofSeconds(50);
    private static final Duration MAX_RECONNECT_PAUSE = Duration.ofMinutes(10);
    private static final String PUSH_STREAM_ID = "push-stream";

    private final Logger logger = LoggerFactory.getLogger(PushConnection.class);
    private final HTTP2Client http2Client;
    private final Gson gson;
    private final Listener listener;
    private final ScheduledExecutorService scheduler;
    private final LongSupplier nanoClock;

    private State state = CLOSED;
    private @Nullable Session session;
    private volatile @Nullable Promise<Session> pendingSession;
    private @Nullable ScheduledFuture<?> waitForPing;
    private @Nullable ScheduledFuture<?> scheduledClose;
    private volatile long openedNanos;
    private volatile long endedNanos;
    private volatile Duration reconnectPause = Duration.ZERO;
    private volatile @Nullable String failure;

    public PushConnection(HTTP2Client http2Client, Gson gson, Listener listener, ScheduledExecutorService scheduler) {
        this(http2Client, gson, listener, scheduler, System::nanoTime);
    }

    PushConnection(HTTP2Client http2Client, Gson gson, Listener listener, ScheduledExecutorService scheduler,
            LongSupplier nanoClock) {
        this.http2Client = http2Client;
        this.gson = gson;
        this.listener = listener;
        this.scheduler = scheduler;
        this.nanoClock = nanoClock;
    }

    public State getState() {
        return state;
    }

    /** Returns why the last connection failed, or null if it did not or a new one is established. */
    public @Nullable String getFailure() {
        return state == CONNECTED ? null : failure;
    }

    private void setState(State newState) {
        this.state = newState;
        listener.onPushConnectionStateChange(state);
    }

    public void open(String amazonSite, String accessToken) {
        cancelWaitForPing();
        Session session = this.session;
        if (state != CLOSED || session != null) {
            logger.warn(
                    "Tried to open a new session in state {} with session {}. Please enable TRACE logging and report a bug.",
                    state, session != null ? session.hashCode() : "<no session>");
            return;
        }
        if (!reconnectPause.isZero() && elapsedSince(endedNanos).compareTo(reconnectPause) < 0) {
            logger.debug("Not reconnecting yet, the last push connection failed");
            return;
        }
        openedNanos = nanoClock.getAsLong();
        setState(State.CONNECTING);

        String host = switch (amazonSite) {
            case "amazon.com" -> "bob-dispatch-prod-na.amazon.com";
            case "amazon.com.br" -> "bob-dispatch-prod-na.amazon.com";
            case "amazon.co.jp" -> "bob-dispatch-prod-fe.amazon.com";
            default -> "bob-dispatch-prod-eu.amazon.com";
        };

        InetSocketAddress address = new InetSocketAddress(host, 443);
        PushSessionHandler sessionHandler = new PushSessionHandler(this);
        @NonNullByDefault({})
        Promise.Completable<Session> sessionPromise = new Promise.Completable<>();
        pendingSession = sessionPromise;
        scheduler.schedule(() -> onConnectTimeout(sessionPromise), CONNECTION_TIMEOUT, TimeUnit.SECONDS);
        sessionPromise.handle((newSession, throwable) -> {
            if (throwable != null) {
                onConnectFailed(sessionPromise, throwable.toString());
            } else if (acceptSession(sessionPromise, newSession)) {
                openPushStream(newSession, host, accessToken);
            }
            return null;
        });
        http2Client.connect(http2Client.getBean(Client.class), address, sessionHandler, sessionPromise);
    }

    private synchronized boolean acceptSession(Promise<Session> sessionPromise, Session newSession) {
        if (!sessionPromise.equals(pendingSession)) {
            logger.debug("Closing session {}, it was opened too late", newSession.hashCode());
            newSession.close(ErrorCode.NO_ERROR.code, null, Callback.NOOP);
            return false;
        }
        logger.trace("Created session with hash {}.", newSession.hashCode());
        this.session = newSession;
        pendingSession = null;
        return true;
    }

    private synchronized void onConnectTimeout(Promise<Session> sessionPromise) {
        if (sessionPromise.equals(pendingSession)) {
            onConnectFailed(sessionPromise, "connection timeout");
        }
    }

    private synchronized void onConnectFailed(Promise<Session> sessionPromise, String reason) {
        if (!sessionPromise.equals(pendingSession)) {
            logger.debug("Ignoring the failure of an abandoned connect: {}", reason);
            return;
        }
        pauseReconnect(MIN_RECONNECT_INTERVAL, reason);
        setState(FAILED);
        closeCurrentSession();
    }

    public void sendPing() {
        Session session = this.session;
        // we need to be connected, have a non-closes session and no running ping-pong
        if (state == CONNECTED && session != null && !session.isClosed() && waitForPing == null) {
            logger.trace("Sending ping in session {}", session.hashCode());
            waitForPing = scheduler.schedule(() -> onStreamEnded(session.hashCode(), "ping timeout"), PING_TIMEOUT,
                    TimeUnit.SECONDS);
            session.ping(new PingFrame(false), Callback.NOOP);
        }
    }

    public synchronized void close() {
        reconnectPause = Duration.ZERO;
        failure = null;
        closeCurrentSession();
    }

    private void closeCurrentSession() {
        cancelWaitForPing();
        cancelScheduledClose();
        setState(State.DISCONNECTING);
        pendingSession = null;
        Session session = this.session;
        this.session = null;
        if (session != null) {
            // after a GOAWAY the session counts as closed, but stays connected until its last stream is gone
            session.getStreams().stream().filter(s -> s.getAttribute(PUSH_STREAM_ID) != null && !s.isReset()).forEach(
                    s -> s.reset(new ResetFrame(s.getId(), ErrorCode.CANCEL_STREAM_ERROR.code), Callback.NOOP));
            session.close(ErrorCode.NO_ERROR.code, null, Callback.NOOP);
        }
        setState(CLOSED);
    }

    private void openPushStream(Session session, String host, String accessToken) {
        Mutable headerFields = HttpFields.build();
        headerFields.put(USER_AGENT, "okhttp/4.3.2-SNAPSHOT");
        headerFields.put(AUTHORIZATION, "Bearer " + accessToken);
        HttpURI uri = HttpURI.from("https://" + host + "/v20160207/directives");
        HeadersFrame headers = new HeadersFrame(new MetaData.Request(GET.asString(), uri, HTTP_2, headerFields), null,
                false);

        PushStreamAdapter eventListener = new PushStreamAdapter(gson, session, this);
        @NonNullByDefault({})
        Promise.Completable<Stream> streamPromise = new Promise.Completable<>();
        scheduler.schedule(() -> onStreamTimeout(session), CONNECTION_TIMEOUT, TimeUnit.SECONDS);
        streamPromise.handle((stream, throwable) -> {
            if (throwable != null) {
                onStreamEnded(session.hashCode(), throwable.toString());
            } else {
                onStreamOpened(session, stream);
            }
            return null;
        });
        session.newStream(headers, streamPromise, eventListener);
    }

    private synchronized void onStreamTimeout(Session session) {
        if (state == State.CONNECTING) {
            onStreamEnded(session.hashCode(), "stream timeout");
        }
    }

    private synchronized void onStreamOpened(Session session, Stream stream) {
        if (!session.equals(this.session)) {
            logger.debug("Session {} was closed while its stream was opened", session.hashCode());
            stream.reset(new ResetFrame(stream.getId(), ErrorCode.CANCEL_STREAM_ERROR.code), Callback.NOOP);
            return;
        }
        logger.debug("Successfully initiated stream for session {}.", session.hashCode());
        stream.setIdleTimeout(0);
        stream.setAttribute(PUSH_STREAM_ID, session);
        setState(State.CONNECTED);
    }

    @Override
    public synchronized void onStreamEnded(int sessionHashCode, String reason) {
        Session currentSession = session;
        if (currentSession == null || currentSession.hashCode() != sessionHashCode) {
            return;
        }
        updateReconnectPause(reason);
        closeCurrentSession();
    }

    private void updateReconnectPause(String reason) {
        boolean endedEarly = elapsedSince(openedNanos).compareTo(MIN_RECONNECT_INTERVAL) < 0;
        pauseReconnect(endedEarly ? longerPause(reconnectPause) : Duration.ZERO, reason);
    }

    private void pauseReconnect(Duration pause, String reason) {
        boolean firstFailure = reconnectPause.isZero() && !pause.isZero();
        reconnectPause = pause;
        failure = pause.isZero() ? null : reason;
        endedNanos = nanoClock.getAsLong();
        if (firstFailure) {
            logger.warn("Push connection failed ({}), next attempt after {} s at the earliest", reason,
                    reconnectPause.toSeconds());
        } else {
            logger.debug("Push connection ended ({}), next attempt after {} s at the earliest", reason,
                    reconnectPause.toSeconds());
        }
    }

    private static Duration longerPause(Duration pause) {
        if (pause.isZero()) {
            return MIN_RECONNECT_INTERVAL;
        }
        Duration doubled = pause.multipliedBy(2);
        return doubled.compareTo(MAX_RECONNECT_PAUSE) < 0 ? doubled : MAX_RECONNECT_PAUSE;
    }

    private Duration elapsedSince(long startNanos) {
        return Duration.ofNanos(nanoClock.getAsLong() - startNanos);
    }

    @Override
    public synchronized void onSessionGoAway(int sessionHashCode) {
        Session currentSession = session;
        if (currentSession == null || currentSession.hashCode() != sessionHashCode) {
            return;
        }
        cancelScheduledClose();
        long remainingNanos = MIN_RECONNECT_INTERVAL.minus(elapsedSince(openedNanos)).toNanos();
        scheduledClose = scheduler.schedule(() -> closeSession(sessionHashCode), Math.max(0, remainingNanos),
                TimeUnit.NANOSECONDS);
    }

    private synchronized void closeSession(int sessionHashCode) {
        Session currentSession = session;
        if (currentSession != null && currentSession.hashCode() == sessionHashCode) {
            close();
        }
    }

    @Override
    public synchronized void onSessionClosed(int sessionHashCode) {
        Session currentSession = session;
        if (currentSession != null && currentSession.hashCode() == sessionHashCode) {
            cancelWaitForPing();
            cancelScheduledClose();
            updateReconnectPause("session closed");
            setState(CLOSED);
            this.session = null;
        } else {
            logger.debug("Received a session closed for session {}, but the current session is {}", sessionHashCode,
                    currentSession != null ? currentSession.hashCode() : "<not set>");
        }
    }

    @Override
    public synchronized void onSessionFailed(int sessionHashCode, String reason) {
        onStreamEnded(sessionHashCode, reason);
    }

    @Override
    public void onPushMessageReceived(PushMessageTO.RenderingUpdateTO renderingUpdate) {
        PushCommandTO pushCommand = gson.fromJson(renderingUpdate.resourceMetadata, PushCommandTO.class);
        if (pushCommand != null) {
            listener.onPushCommandReceived(pushCommand);
        }
    }

    @Override
    public void onSessionPingReceived() {
        logger.trace("Cancelling pingWaitJob");
        cancelWaitForPing();
    }

    private void cancelWaitForPing() {
        ScheduledFuture<?> waitForPing = this.waitForPing;
        if (waitForPing != null) {
            waitForPing.cancel(true);
            this.waitForPing = null;
        }
    }

    private void cancelScheduledClose() {
        ScheduledFuture<?> scheduledClose = this.scheduledClose;
        if (scheduledClose != null) {
            scheduledClose.cancel(false);
            this.scheduledClose = null;
        }
    }

    public interface Listener {
        void onPushConnectionStateChange(State state);

        void onPushCommandReceived(PushCommandTO pushCommand);
    }

    public enum State {
        CLOSED,
        CONNECTING,
        CONNECTED,
        DISCONNECTING,
        FAILED
    }
}
