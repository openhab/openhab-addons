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
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.mielecloud.internal.MieleCloudBindingConstants;
import org.openhab.binding.mielecloud.internal.webservice.ConnectionError;
import org.openhab.binding.mielecloud.internal.webservice.HttpUtil;
import org.openhab.binding.mielecloud.internal.webservice.exception.AuthorizationFailedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceDisconnectSseException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceException;
import org.openhab.binding.mielecloud.internal.webservice.exception.MieleWebserviceTransientException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;
import org.openhab.core.common.NamedThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An active or inactive SSE connection emitting a stream of events.
 *
 * @author Björn Lange - Initial Contribution
 * @author Christian Schreiner - Handle each connection attempt once and back off on server errors
 */
@NonNullByDefault
public final class SseConnection {
    /**
     * The Miele cloud sends ping events in regular intervals (about every 20 seconds as observed by other clients), so
     * a single delayed ping must not be treated as a dead connection.
     */
    private static final long CONNECTION_TIMEOUT = 60;
    private static final TimeUnit CONNECTION_TIMEOUT_UNIT = TimeUnit.SECONDS;

    /**
     * The stream parser blocks its thread for as long as the connection is open. It must not run on the scheduler that
     * is shared with other bindings, and a fixed-size pool would limit the number of bridges that receive events. Each
     * stream therefore gets its own thread, which ends when the request of that stream completes or is aborted.
     */
    private static final ThreadFactory STREAM_PARSER_THREAD_FACTORY = new NamedThreadFactory(
            MieleCloudBindingConstants.BINDING_ID + "-sse", true);

    private final Logger logger = LoggerFactory.getLogger(SseConnection.class);

    private final String endpoint;
    private final SseRequestFactory requestFactory;
    private final ScheduledExecutorService scheduler;
    private final Executor streamParserExecutor;
    private final BackoffStrategy backoffStrategy;

    private final List<SseListener> listeners = new ArrayList<>();

    private boolean active = false;

    private int failedConnectionAttempts = 0;

    /**
     * Identifies the current connection attempt, so that callbacks of superseded attempts can be ignored.
     */
    private int connectionAttempt = 0;

    @Nullable
    private Request sseRequest;

    @Nullable
    private ScheduledFuture<?> reconnectFuture;

    /**
     * Creates a new {@link SseConnection} to the given endpoint.
     *
     * Note: It is required to call {@link #connect()} in order to open the connection and start receiving events.
     *
     * @param endpoint The endpoint to connect to.
     * @param requestFactory Factory for creating requests.
     * @param scheduler Scheduler to run reconnect attempts on.
     */
    public SseConnection(String endpoint, SseRequestFactory requestFactory, ScheduledExecutorService scheduler) {
        this(endpoint, requestFactory, scheduler, task -> STREAM_PARSER_THREAD_FACTORY.newThread(task).start(),
                new ExponentialBackoffWithJitter());
    }

    /**
     * Creates a new {@link SseConnection} to the given endpoint.
     *
     * Note: It is required to call {@link #connect()} in order to open the connection and start receiving events.
     *
     * @param endpoint The endpoint to connect to.
     * @param requestFactory Factory for creating requests.
     * @param scheduler Scheduler to run reconnect attempts on.
     * @param streamParserExecutor Executor to run the blocking event stream parser on.
     * @param backoffStrategy Strategy for deriving the wait time between connection attempts.
     */
    SseConnection(String endpoint, SseRequestFactory requestFactory, ScheduledExecutorService scheduler,
            Executor streamParserExecutor, BackoffStrategy backoffStrategy) {
        this.endpoint = endpoint;
        this.requestFactory = requestFactory;
        this.scheduler = scheduler;
        this.streamParserExecutor = streamParserExecutor;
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

        cancelReconnect();

        logger.debug("Opening SSE connection...");
        Request sseRequest = createRequest();
        if (sseRequest == null) {
            logger.warn("Could not create SSE request, not opening SSE connection.");
            return;
        }

        final InputStreamResponseListener stream = new InputStreamResponseListener();
        SseStreamParser eventStreamParser = new SseStreamParser(stream.getInputStream(), this::onServerSentEvent);

        int attempt = ++connectionAttempt;
        sseRequest.onResponseHeaders(response -> onResponseHeaders(response, eventStreamParser))
                .onComplete(result -> onConnectionComplete(attempt, result));
        this.sseRequest = sseRequest;
        sseRequest.send(stream);
    }

    private void onResponseHeaders(Response response, SseStreamParser eventStreamParser) {
        int status = response.getStatus();
        if (HttpStatus.isSuccess(status)) {
            streamParserExecutor.execute(eventStreamParser::parseAndDispatchEvents);
        } else {
            // The body of an error response is not an event stream. The response is aborted instead of being read so
            // that it completes immediately; the status is evaluated in onConnectionComplete.
            response.abort(new HttpResponseException("SSE request failed with HTTP status " + status, response));
        }
    }

    @Nullable
    private Request createRequest() {
        Request sseRequest = requestFactory.createSseRequest(endpoint);
        if (sseRequest == null) {
            return null;
        }

        return sseRequest.timeout(0, TimeUnit.SECONDS).idleTimeout(CONNECTION_TIMEOUT, CONNECTION_TIMEOUT_UNIT);
    }

    /**
     * Handles the end of an SSE request. This is the only place where the end of a connection attempt is evaluated, so
     * each attempt schedules at most one reconnect.
     */
    private synchronized void onConnectionComplete(int attempt, @Nullable Result result) {
        if (attempt != connectionAttempt || sseRequest == null) {
            logger.debug("Ignoring completion of a superseded SSE request.");
            return;
        }
        sseRequest = null;

        if (result == null) {
            logger.warn("SSE stream was closed but there was no result delivered.");
            onConnectionError(ConnectionError.SSE_STREAM_ENDED);
            return;
        }

        Response response = result.getResponse();
        if (response == null) {
            logger.warn("SSE stream was closed without response.");
            onConnectionError(ConnectionError.SSE_STREAM_ENDED);
            return;
        }

        Throwable failure = result.getFailure();
        if (failure != null) {
            logger.debug("SSE connection failed: {}", failure.toString());
            if (failure instanceof TimeoutException) {
                onConnectionError(ConnectionError.TIMEOUT);
                return;
            }
        }

        onConnectionClosed(response);
    }

    private void onConnectionClosed(Response response) {
        try {
            HttpUtil.checkHttpSuccess(response);
            onConnectionError(ConnectionError.SSE_STREAM_ENDED);
        } catch (AuthorizationFailedException e) {
            onConnectionError(ConnectionError.AUTHORIZATION_FAILED);
        } catch (TooManyRequestsException e) {
            long secondsUntilRetry = e.getSecondsUntilRetry();
            if (secondsUntilRetry < 0) {
                onConnectionError(ConnectionError.TOO_MANY_RERQUESTS);
            } else {
                onConnectionError(ConnectionError.TOO_MANY_RERQUESTS, secondsUntilRetry);
            }
        } catch (MieleWebserviceTransientException e) {
            onConnectionError(e.getConnectionError());
        } catch (MieleWebserviceException e) {
            onConnectionError(e.getConnectionError());
        }
    }

    private void onConnectionError(ConnectionError connectionError) {
        onConnectionError(connectionError, backoffStrategy.getSecondsUntilRetry(failedConnectionAttempts));
    }

    private synchronized void onConnectionError(ConnectionError connectionError, long secondsUntilRetry) {
        if (!active) {
            return;
        }

        if (connectionError != ConnectionError.AUTHORIZATION_FAILED) {
            scheduleReconnect(secondsUntilRetry);
        }

        fireConnectionError(connectionError);
        failedConnectionAttempts++;
    }

    private void scheduleReconnect(long secondsUntilRetry) {
        long retryInSeconds = Math.max(backoffStrategy.getMinimumSecondsUntilRetry(),
                Math.min(secondsUntilRetry, backoffStrategy.getMaximumSecondsUntilRetry()));
        cancelReconnect();
        reconnectFuture = scheduler.schedule(this::connectInternal, retryInSeconds, TimeUnit.SECONDS);
        logger.debug("Scheduled reconnect attempt for Miele webservice to take place in {} seconds", retryInSeconds);
    }

    private void cancelReconnect() {
        ScheduledFuture<?> reconnectFuture = this.reconnectFuture;
        if (reconnectFuture != null) {
            reconnectFuture.cancel(false);
            this.reconnectFuture = null;
        }
    }

    public synchronized void disconnect() {
        active = false;
        cancelReconnect();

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
