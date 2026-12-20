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
package org.openhab.binding.ojelectronics.internal.services;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.ojelectronics.internal.common.OJGSonBuilder;
import org.openhab.binding.ojelectronics.internal.common.SignalRLogger;
import org.openhab.binding.ojelectronics.internal.config.OJElectronicsBridgeConfiguration;
import org.openhab.binding.ojelectronics.internal.models.SignalRResultModel;
import org.openhab.binding.ojelectronics.internal.models.groups.GroupContentResponseModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.signalr4j.client.Connection;
import com.github.signalr4j.client.ConnectionState;
import com.github.signalr4j.client.Platform;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

/**
 * Handles the refreshing of the devices of a session
 *
 * @author Christian Kittel - Initial Contribution
 * @author Arne Seime - Restart a lost SignalR connection, ignore callbacks of stopped connections
 */
@NonNullByDefault
public final class RefreshService implements AutoCloseable {

    private final OJElectronicsBridgeConfiguration config;
    private final Logger logger = LoggerFactory.getLogger(RefreshService.class);
    private final HttpClient httpClient;
    private final Gson gson = OJGSonBuilder.getGSon();

    private final Function<String, Connection> connectionFactory;

    private @Nullable Consumer<@Nullable String> connectionLost;
    private @Nullable Runnable connectionInterrupted;
    private @Nullable BiConsumer<@Nullable GroupContentResponseModel, @Nullable String> initializationDone;
    private @Nullable BiConsumer<@Nullable SignalRResultModel, @Nullable String> refreshDone;
    private @Nullable Runnable unauthorized;
    // replaced by every start() and cleared by stop(), so callbacks and responses of an earlier run are ignored
    private volatile @Nullable Run currentRun;

    /**
     * The state of one start() of the service. Callbacks and responses only act on the run they belong to.
     */
    private final class Run {
        private final String sessionId;
        private final Connection connection;
        // guarded by RefreshService.this
        private boolean initializing;
        // guarded by RefreshService.this, set by the connected callback of the connection
        private boolean connected;

        private Run(String sessionId) {
            this.sessionId = sessionId;
            this.connection = createSignalRConnection(this);
        }
    }

    /**
     * Creates a new instance of {@link RefreshService}
     *
     * @param config Configuration of the bridge
     * @param httpClient HTTP client
     */
    public RefreshService(OJElectronicsBridgeConfiguration config, HttpClient httpClient) {
        this(config, httpClient, url -> new Connection(url, new SignalRLogger()));
        Platform.loadPlatformComponent(null);
    }

    RefreshService(OJElectronicsBridgeConfiguration config, HttpClient httpClient,
            Function<String, Connection> connectionFactory) {
        this.config = config;
        this.httpClient = httpClient;
        this.connectionFactory = connectionFactory;
    }

    /**
     * Starts refreshing all thing values
     *
     * @param sessionId Session-Id
     * @param refreshDone This method is called if refreshing is done.
     * @param connectionLost This method is called if no connection could established.
     * @param connectionInterrupted This method is called if an established SignalR connection is lost while the
     *            session may still be valid, for example when the server's keep-alive messages are late.
     * @param unauthorized This method is called if the result is unauthorized.
     */
    public void start(String sessionId,
            BiConsumer<@Nullable GroupContentResponseModel, @Nullable String> initializationDone,
            BiConsumer<@Nullable SignalRResultModel, @Nullable String> refreshDone,
            Consumer<@Nullable String> connectionLost, Runnable connectionInterrupted, Runnable unauthorized) {
        logger.trace("RefreshService.startService()");
        final Run run;
        final Run previousRun;
        synchronized (this) {
            this.connectionLost = connectionLost;
            this.connectionInterrupted = connectionInterrupted;
            this.initializationDone = initializationDone;
            this.refreshDone = refreshDone;
            this.unauthorized = unauthorized;

            run = new Run(sessionId);
            previousRun = currentRun;
            currentRun = run;
        }
        // outside the lock: the library calls back into this service while holding its own locks
        if (previousRun != null) {
            stopIfConnected(previousRun);
        }
        initializeGroups(run, true);
    }

    /**
     * Stops refreshing.
     */
    public void stop() {
        final Run run;
        synchronized (this) {
            run = currentRun;
            currentRun = null;
        }
        if (run != null) {
            stopIfConnected(run);
        }
    }

    /**
     * Stops the connection of a run that is no longer current, if it has connected. A connection that has not connected
     * yet is stopped by its connected callback instead.
     */
    private void stopIfConnected(Run run) {
        // signalr4j 2.0.4 cannot stop or disconnect a connection that is still connecting: stop() fails with a
        // NullPointerException until a transport has been chosen, and disconnect() makes the transport selection try
        // the next transport.
        // The caller has replaced currentRun before this reads the flag, and the connected callback sets the flag and
        // reads currentRun in one section under this lock, so at least one of the two stops the connection. If both
        // do, the second stop() returns early in the library.
        final boolean connected;
        synchronized (this) {
            connected = run.connected;
        }
        if (connected) {
            stopQuietly(run.connection);
        }
    }

    private void stopQuietly(Connection connection) {
        try {
            connection.stop();
        } catch (NullPointerException e) {
            // signalr4j 2.0.4 also fails like this if the library disconnects the connection concurrently, for
            // example after a heartbeat timeout; the connection is then already disconnected. The library leaves the
            // connection marked as aborting, which does no harm because a connection is never started again.
            logger.debug("Stopping the SignalR connection failed", e);
        }
    }

    private boolean isCurrent(Run run) {
        return run.equals(currentRun);
    }

    private Connection createSignalRConnection(Run run) {
        Connection signalRConnection = connectionFactory.apply(config.getSignalRUrl());
        // the library's own reconnect loops without backoff, see OJCloudHandler for how a lost connection is restarted
        signalRConnection.setReconnectOnError(false);
        signalRConnection.received(json -> {
            if (isCurrent(run) && json != null && json.isJsonObject()) {
                BiConsumer<@Nullable SignalRResultModel, @Nullable String> refreshDone = this.refreshDone;
                if (refreshDone != null) {
                    logger.trace("refresh {}", json);
                    try {
                        SignalRResultModel content = Objects
                                .requireNonNull(gson.fromJson(json, SignalRResultModel.class));
                        refreshDone.accept(content, null);
                    } catch (JsonSyntaxException exception) {
                        logger.debug("Error mapping Result to model", exception);
                        refreshDone.accept(null, exception.getMessage());
                    }
                }
            }
        });
        signalRConnection.stateChanged((oldState, newState) -> {
            logger.trace("Connection state changed from {} to {}", oldState, newState);
            if (newState == ConnectionState.Disconnected && isCurrent(run)) {
                // the library also reconnects when the server asks it to, regardless of setReconnectOnError(false);
                // a failed reconnect ends in Disconnected from Reconnecting
                if (oldState == ConnectionState.Connected || oldState == ConnectionState.Reconnecting) {
                    handleConnectionInterrupted();
                } else {
                    handleConnectionLost("Connection broken");
                }
            }
        });
        signalRConnection.reconnected(() -> {
            initializeGroups(run, false);
        });
        signalRConnection.connected(() -> {
            final boolean current;
            synchronized (this) {
                run.connected = true;
                current = isCurrent(run);
            }
            if (current) {
                signalRConnection.send(run.sessionId);
            } else {
                // the run was replaced or stopped while the connection was still connecting, see stopIfConnected
                stopQuietly(signalRConnection);
            }
        });
        signalRConnection.error(error -> logger.debug("SignalR error {}", error.getLocalizedMessage()));
        return signalRConnection;
    }

    private void initializeGroups(Run run, boolean shouldStartSignalRService) {
        synchronized (this) {
            if (!isCurrent(run) || run.initializing) {
                return;
            }
            run.initializing = true;
        }
        logger.trace("initializeGroups started");
        final Runnable unauthorized = this.unauthorized;
        createRequest(run.sessionId).send(new BufferingResponseListener() {
            @Override
            public void onComplete(@Nullable Result result) {
                try {
                    if (result == null || !isCurrent(run)) {
                        return;
                    }
                    if (result.isFailed()) {
                        final Throwable failure = result.getFailure();
                        // the cloud answers an expired session with 401 without a WWW-Authenticate header, which
                        // Jetty reports as a failed request that still carries the response
                        final Response response = result.getResponse();
                        if (response != null && isUnauthorized(response.getStatus())) {
                            logger.debug("Session rejected while initializing groups (HTTP-Status {})",
                                    response.getStatus());
                            handleUnauthorized(unauthorized);
                        } else {
                            logger.debug("Error initializing groups", failure);
                            handleConnectionLost(failure.getLocalizedMessage());
                        }
                    } else {
                        int status = result.getResponse().getStatus();
                        logger.trace("HTTP-Status {}", status);
                        if (isUnauthorized(status)) {
                            handleUnauthorized(unauthorized);
                        } else if (status == HttpStatus.OK_200) {
                            initializationDone(Objects.requireNonNull(getContentAsString()));
                            if (shouldStartSignalRService) {
                                startConnection(run);
                            }
                        } else {
                            logger.warn("unsupported HTTP-Status {}", status);
                            handleConnectionLost(null);
                        }
                    }
                } finally {
                    logger.trace("initializeGroups completed");
                    synchronized (RefreshService.this) {
                        run.initializing = false;
                    }
                }
            }
        });
    }

    private void startConnection(Run run) {
        if (!isCurrent(run)) {
            return;
        }
        // if a concurrent start() or stop() replaces the run from here on, the connected callback stops the connection
        run.connection.start();
    }

    private static boolean isUnauthorized(int status) {
        return status == HttpStatus.UNAUTHORIZED_401 || status == HttpStatus.FORBIDDEN_403;
    }

    private void handleUnauthorized(@Nullable Runnable unauthorized) {
        if (unauthorized != null) {
            unauthorized.run();
        } else {
            handleConnectionLost(null);
        }
    }

    private Request createRequest(String sessionId) {
        return httpClient.newRequest(config.getRestApiUrl() + "/Group/GroupContents").param("sessionid", sessionId)
                .param("apiKey", config.apiKey).method(HttpMethod.GET);
    }

    private void initializationDone(String responseBody) {
        BiConsumer<@Nullable GroupContentResponseModel, @Nullable String> refreshDone = this.initializationDone;
        if (refreshDone != null) {
            logger.trace("initializationDone {}", responseBody);
            try {
                GroupContentResponseModel content = Objects
                        .requireNonNull(gson.fromJson(responseBody, GroupContentResponseModel.class));
                refreshDone.accept(content, null);
            } catch (JsonSyntaxException exception) {
                logger.debug("Error mapping Result to model", exception);
                refreshDone.accept(null, exception.getMessage());
            }
        }
    }

    private void handleConnectionLost(@Nullable String message) {
        final Consumer<@Nullable String> connectionLost = this.connectionLost;
        if (connectionLost != null) {
            connectionLost.accept(message);
        }
    }

    private void handleConnectionInterrupted() {
        final Runnable connectionInterrupted = this.connectionInterrupted;
        if (connectionInterrupted != null) {
            connectionInterrupted.run();
        }
    }

    @Override
    public void close() {
        stop();
    }
}
