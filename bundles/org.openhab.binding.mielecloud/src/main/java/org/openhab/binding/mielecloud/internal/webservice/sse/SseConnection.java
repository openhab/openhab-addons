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
package org.openhab.binding.mielecloud.internal.webservice.sse;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.openhab.binding.mielecloud.internal.webservice.ConnectionError;
import org.openhab.binding.mielecloud.internal.webservice.HttpUtil;
import org.openhab.binding.mielecloud.internal.webservice.exception.AuthorizationFailedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceDisconnectSseException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceTransientException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;
import org.openhab.binding.mielecloud.internal.webservice.retry.AuthorizationFailedRetryStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An active or inactive SSE connection emitting a stream of events.
 *
 * @author Björn Lange - Initial Contribution
 */
@NonNullByDefault
public final class SseConnection {
    private static final long CONNECTION_TIMEOUT = 30;
    private static final TimeUnit CONNECTION_TIMEOUT_UNIT = TimeUnit.SECONDS;

    private final Logger logger = LoggerFactory.getLogger(SseConnection.class);

    private final String endpoint;
    private final SseRequestFactory requestFactory;
    private final ScheduledExecutorService scheduler;
    private final BackoffStrategy backoffStrategy;

    private final List<SseListener> listeners = new ArrayList<>();

    private boolean active = false;

    private int failedConnectionAttempts = 0;

    // Per-attempt state, only accessed while holding the monitor of this connection. A failed attempt can be reported
    // by two independent callbacks (stream parser and request completion). This must not cause two reconnects or two
    // token refreshes. Attempt IDs only increase, so reports are compared with "<=" and ">" instead of equality.
    private long attemptId = 0;
    private long reconnectScheduledForAttempt = -1;
    private long authReportedForAttempt = -1;

    @Nullable
    private Request sseRequest;

    /**
     * Creates a new {@link SseConnection} to the given endpoint.
     *
     * Note: It is required to call {@link #connect()} in order to open the connection and start receiving events.
     *
     * @param endpoint The endpoint to connect to.
     * @param requestFactory Factory for creating requests.
     * @param scheduler Scheduler to run scheduled and concurrent tasks on.
     */
    public SseConnection(String endpoint, SseRequestFactory requestFactory, ScheduledExecutorService scheduler) {
        this(endpoint, requestFactory, scheduler, new ExponentialBackoffWithJitter());
    }

    /**
     * Creates a new {@link SseConnection} to the given endpoint.
     *
     * Note: It is required to call {@link #connect()} in order to open the connection and start receiving events.
     *
     * @param endpoint The endpoint to connect to.
     * @param requestFactory Factory for creating requests.
     * @param scheduler Scheduler to run scheduled and concurrent tasks on.
     * @param backoffStrategy Strategy for deriving the wait time between connection attempts.
     */
    SseConnection(String endpoint, SseRequestFactory requestFactory, ScheduledExecutorService scheduler,
            BackoffStrategy backoffStrategy) {
        this.endpoint = endpoint;
        this.requestFactory = requestFactory;
        this.scheduler = scheduler;
        this.backoffStrategy = backoffStrategy;
    }

    public synchronized void connect() {
        active = true;
        connectInternal();
    }

    private synchronized void connectInternal() {
        if (!active) {
            return;
        }

        Request runningRequest = this.sseRequest;
        if (runningRequest != null) {
            return;
        }

        logger.debug("Opening SSE connection...");
        Request sseRequest = createRequest();
        if (sseRequest == null) {
            logger.warn("Could not create SSE request, not opening SSE connection.");
            return;
        }

        final long currentAttemptId = ++attemptId;
        final InputStreamResponseListener stream = new InputStreamResponseListener();
        SseStreamParser eventStreamParser = new SseStreamParser(stream.getInputStream(), this::onServerSentEvent,
                exception -> onSseStreamClosed(exception, currentAttemptId));

        sseRequest = sseRequest
                .onResponseHeaders(
                        response -> scheduler.schedule(eventStreamParser::parseAndDispatchEvents, 0, TimeUnit.SECONDS))
                .onComplete(result -> onConnectionComplete(result, currentAttemptId));
        sseRequest.send(stream);
        this.sseRequest = sseRequest;
    }

    @Nullable
    private Request createRequest() {
        Request sseRequest = requestFactory.createSseRequest(endpoint);
        if (sseRequest == null) {
            return null;
        }

        return sseRequest.timeout(0, TimeUnit.SECONDS).idleTimeout(CONNECTION_TIMEOUT, CONNECTION_TIMEOUT_UNIT);
    }

    private synchronized void onSseStreamClosed(@Nullable Throwable exception, long reportedAttempt) {
        if (exception != null && AuthorizationFailedRetryStrategy.JETTY_401_HEADER_BODY_MISMATCH_EXCEPTION_MESSAGE
                .equals(exception.getMessage())) {
            onConnectionError(ConnectionError.AUTHORIZATION_FAILED, reportedAttempt);
        } else if (exception instanceof TimeoutException) {
            onConnectionError(ConnectionError.TIMEOUT, reportedAttempt);
        } else {
            onConnectionError(ConnectionError.SSE_STREAM_ENDED, reportedAttempt);
        }
    }

    private synchronized void onConnectionComplete(@Nullable Result result, long reportedAttempt) {
        sseRequest = null;

        if (result == null) {
            logger.warn("SSE stream was closed but there was no result delivered.");
            onConnectionError(ConnectionError.SSE_STREAM_ENDED, reportedAttempt);
            return;
        }

        Response response = result.getResponse();
        if (response == null) {
            logger.warn("SSE stream was closed without response.");
            onConnectionError(ConnectionError.SSE_STREAM_ENDED, reportedAttempt);
            return;
        }

        onConnectionClosed(response, reportedAttempt);
    }

    private void onConnectionClosed(Response response, long reportedAttempt) {
        try {
            HttpUtil.checkHttpSuccess(response);
            onConnectionError(ConnectionError.SSE_STREAM_ENDED, reportedAttempt);
        } catch (AuthorizationFailedException e) {
            onConnectionError(ConnectionError.AUTHORIZATION_FAILED, reportedAttempt);
        } catch (TooManyRequestsException e) {
            long secondsUntilRetry = e.getSecondsUntilRetry();
            if (secondsUntilRetry < 0) {
                onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, reportedAttempt);
            } else {
                onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, secondsUntilRetry, reportedAttempt);
            }
        } catch (MieleWebserviceTransientException e) {
            onConnectionError(e.getConnectionError(), 0, reportedAttempt);
        } catch (MieleWebserviceException e) {
            onConnectionError(e.getConnectionError(), reportedAttempt);
        }
    }

    private void onConnectionError(ConnectionError connectionError, long reportedAttempt) {
        onConnectionError(connectionError, backoffStrategy.getSecondsUntilRetry(failedConnectionAttempts),
                reportedAttempt);
    }

    /**
     * Handles an error report of a connection attempt: schedules at most one reconnect per attempt, forwards an
     * authorization failure at most once per attempt and notifies the listeners.
     *
     * @param connectionError The reported error.
     * @param secondsUntilRetry The requested wait time before the reconnect, limited by the backoff strategy.
     * @param reportedAttempt The ID of the connection attempt the report belongs to.
     */
    private synchronized void onConnectionError(ConnectionError connectionError, long secondsUntilRetry,
            long reportedAttempt) {
        if (!active) {
            return;
        }

        if (connectionError == ConnectionError.AUTHORIZATION_FAILED) {
            // Also drops a late report of an older attempt, so it cannot trigger a second token refresh.
            if (reportedAttempt <= authReportedForAttempt) {
                logger.debug("Ignoring duplicate authorization failure of connection attempt {}.", reportedAttempt);
                return;
            }
            authReportedForAttempt = reportedAttempt;
        }

        // A failed attempt may be reported more than once. Only the first report of an attempt schedules the
        // reconnect. A late report of an older attempt does not schedule one either, but is still forwarded and
        // counted.
        if (reportedAttempt > reconnectScheduledForAttempt) {
            scheduleReconnect(secondsUntilRetry);
            reconnectScheduledForAttempt = reportedAttempt;
        }

        fireConnectionError(connectionError);
        failedConnectionAttempts++;
    }

    private void scheduleReconnect(long secondsUntilRetry) {
        long retryInSeconds = Math.max(backoffStrategy.getMinimumSecondsUntilRetry(),
                Math.min(secondsUntilRetry, backoffStrategy.getMaximumSecondsUntilRetry()));
        scheduler.schedule(this::connectInternal, retryInSeconds, TimeUnit.SECONDS);
        logger.debug("Scheduled reconnect attempt for Miele webservice to take place in {} seconds", retryInSeconds);
    }

    public synchronized void disconnect() {
        active = false;

        Request runningRequest = sseRequest;
        if (runningRequest == null) {
            logger.debug("SSE connection is not established, skipping SSE disconnect.");
            return;
        }

        logger.debug("Disconnecting SSE");
        runningRequest.abort(new MieleWebserviceDisconnectSseException());
        sseRequest = null;
        logger.debug("Disconnected");
    }

    private void onServerSentEvent(ServerSentEvent event) {
        failedConnectionAttempts = 0;
        listeners.forEach(l -> l.onServerSentEvent(event));
    }

    private void fireConnectionError(ConnectionError connectionError) {
        listeners.forEach(l -> l.onConnectionError(connectionError, failedConnectionAttempts));
    }

    public void addSseListener(SseListener listener) {
        listeners.add(listener);
    }
}
