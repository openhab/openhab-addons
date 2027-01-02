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
package org.openhab.binding.gowa.internal.handler;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.gowa.internal.GoWAConfiguration;
import org.openhab.binding.gowa.internal.action.GoWAActions;
import org.openhab.binding.gowa.internal.api.GoWAApiClient;
import org.openhab.binding.gowa.internal.api.GoWAApiException;
import org.openhab.binding.gowa.internal.api.GoWADeviceStatus;
import org.openhab.binding.gowa.internal.api.GoWASendRateLimiter;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link GoWAHandler} represents one GoWA gateway device. It watches the
 * device's connection state and sends messages on behalf of rule actions.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class GoWAHandler extends BaseThingHandler {

    private static final long DEFAULT_PAUSE_SECONDS = 60;

    private final Logger logger = LoggerFactory.getLogger(GoWAHandler.class);

    private final HttpClient httpClient;

    private GoWAConfiguration config = new GoWAConfiguration();
    private volatile @Nullable GoWAApiClient apiClient;
    private volatile @Nullable ScheduledFuture<?> pollJob;
    private volatile GoWASendRateLimiter limiter = new GoWASendRateLimiter(0);

    public GoWAHandler(Thing thing, HttpClient httpClient) {
        super(thing);
        this.httpClient = httpClient;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(GoWAActions.class);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // no channels in this version
    }

    @Override
    public void initialize() {
        config = getConfigAs(GoWAConfiguration.class);
        if (config.baseUrl.isBlank() || config.username.isBlank() || config.password.isBlank()
                || config.deviceId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-missing-parameters");
            return;
        }
        if (!isHttpUrl(config.baseUrl)) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-invalid-url");
            return;
        }
        limiter = new GoWASendRateLimiter(config.minSendInterval);
        apiClient = new GoWAApiClient(httpClient, config.baseUrl, config.username, config.password, config.deviceId);
        updateStatus(ThingStatus.UNKNOWN);
        pollJob = scheduler.scheduleWithFixedDelay(this::poll, 0, Math.max(config.refreshInterval, 10),
                TimeUnit.SECONDS);
    }

    private static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            return uri.getHost() != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public void dispose() {
        ScheduledFuture<?> job = pollJob;
        if (job != null) {
            job.cancel(true);
            pollJob = null;
        }
        apiClient = null;
    }

    private void poll() {
        GoWAApiClient client = apiClient;
        if (client == null) {
            return;
        }
        try {
            GoWADeviceStatus status = client.getDeviceStatus();
            if (status.loggedIn() && status.connected()) {
                updateStatus(ThingStatus.ONLINE);
            } else if (status.loggedIn()) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.device-not-connected");
            } else {
                updateStatus(ThingStatusDetail.AUTHORIZATION_PENDING, "@text/offline.device-not-logged-in");
            }
        } catch (GoWAApiException e) {
            handleFailure(e);
        } catch (RuntimeException e) {
            // keep the scheduled check alive after an unexpected failure
            logger.debug("Unexpected error while checking the device state", e);
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, communicationError(String.valueOf(e.getMessage())));
        }
    }

    private void handleFailure(GoWAApiException e) {
        switch (e.getKind()) {
            case AUTHENTICATION ->
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error-credentials");
            case COMMUNICATION, RATE_LIMITED, PAUSED, REQUEST ->
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, communicationError(e.getMessage()));
        }
    }

    private static String communicationError(@Nullable String detail) {
        String safe = String.valueOf(detail).replace("\\", "\\\\").replace("\"", "\\\"");
        return "@text/offline.communication-error [ \"" + safe + "\" ]";
    }

    /**
     * Sends a text message.
     *
     * @return the id of the sent message, or null if sending failed
     */
    public @Nullable String sendMessage(@Nullable String recipient, String text) {
        GoWAApiClient client = apiClient;
        String to = resolveRecipient(recipient);
        if (client == null || to == null) {
            return null;
        }
        try {
            limiter.acquire();
            return client.sendMessage(to, text);
        } catch (GoWAApiException e) {
            return sendFailed("message", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private @Nullable String sendFailed(String what, GoWAApiException e) {
        switch (e.getKind()) {
            case RATE_LIMITED -> {
                limiter.blockFor(e.getRetryAfterSeconds() > 0 ? e.getRetryAfterSeconds() : DEFAULT_PAUSE_SECONDS);
                logger.warn("Could not send {}: {}", what, e.getMessage());
            }
            case REQUEST -> logger.warn("Could not send {}: {}", what, e.getMessage());
            case AUTHENTICATION, COMMUNICATION -> {
                // an unreachable gateway or rejected credentials are shown as the Thing status
                handleFailure(e);
                logger.debug("Could not send {}: {}", what, e.getMessage());
            }
            case PAUSED -> logger.debug("Could not send {}: {}", what, e.getMessage());
        }
        return null;
    }

    private @Nullable String resolveRecipient(@Nullable String recipient) {
        String to = recipient == null || recipient.isBlank() ? config.defaultRecipient : recipient;
        if (to.isBlank()) {
            logger.warn("No recipient given and no default recipient configured");
            return null;
        }
        return to;
    }
}
