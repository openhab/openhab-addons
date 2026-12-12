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
package org.openhab.binding.nuki.internal.handler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.nuki.internal.configuration.NukiBridgeConfiguration;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;
import org.openhab.binding.nuki.internal.dataexchange.BridgeCallbackAddResponse;
import org.openhab.binding.nuki.internal.dataexchange.BridgeCallbackListResponse;
import org.openhab.binding.nuki.internal.dataexchange.BridgeCallbackRemoveResponse;
import org.openhab.binding.nuki.internal.dataexchange.BridgeInfoResponse;
import org.openhab.binding.nuki.internal.dataexchange.NukiHttpClient;
import org.openhab.binding.nuki.internal.discovery.NukiDeviceDiscoveryService;
import org.openhab.binding.nuki.internal.dto.BridgeApiCallbackListCallbackDto;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.core.UriBuilder;

/**
 * The {@link NukiBridgeHandler} is responsible for handling commands, which are
 * sent to one of the channels.
 *
 * @author Markus Katter - Initial contribution
 * @author Jan Vybíral - Improved callback handling
 * @author Leo Siepel - Guard bridge initialization and disposal
 */
@NonNullByDefault
public class NukiBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(NukiBridgeHandler.class);
    private static final int JOB_INTERVAL = 600;

    private final HttpClient httpClient;
    private volatile @Nullable NukiHttpClient nukiHttpClient;
    private @Nullable NukiHttpClient checkingClient;
    @Nullable
    private final String callbackUrl;
    @Nullable
    private ScheduledFuture<?> checkBridgeOnlineJob;
    private NukiBridgeConfiguration config = new NukiBridgeConfiguration();

    public NukiBridgeHandler(Bridge bridge, HttpClient httpClient, @Nullable String callbackUrl) {
        super(bridge);
        logger.debug("Instantiating NukiBridgeHandler({}, {}, {})", bridge, httpClient, callbackUrl);
        this.callbackUrl = callbackUrl;
        this.httpClient = httpClient;
    }

    public @Nullable NukiHttpClient getNukiHttpClient() {
        return nukiHttpClient;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public boolean isCurrentClient(NukiHttpClient client) {
        return nukiHttpClient == client;
    }

    @Override
    public synchronized void initialize() {
        if (nukiHttpClient != null) {
            return;
        }
        NukiBridgeConfiguration config = getConfigAs(NukiBridgeConfiguration.class);
        this.config = config;
        String ip = config.ip;
        Integer port = config.port;
        String apiToken = config.apiToken;

        if (ip == null || port == null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "IP setting is unset");
        } else if (apiToken == null || apiToken.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "apiToken setting is unset");
        } else {
            NukiHttpClient client = new NukiHttpClient(httpClient,
                    new NukiLinkBuilder(ip, port, apiToken, config.secureToken));
            nukiHttpClient = client;
            scheduler.execute(() -> checkBridgeOnline(client, true));
            checkBridgeOnlineJob = scheduler.scheduleWithFixedDelay(() -> checkBridgeOnline(client), JOB_INTERVAL,
                    JOB_INTERVAL, TimeUnit.SECONDS);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand({}, {}) for {} not implemented", channelUID, command, getThing().getUID());
    }

    @Override
    public void dispose() {
        @Nullable
        NukiHttpClient client;
        @Nullable
        String callback;
        synchronized (this) {
            client = nukiHttpClient;
            if (client != null) {
                client.stopAcceptingRequests();
            }
            nukiHttpClient = null;
            callback = config.manageCallbacks ? callbackUrl : null;
            ScheduledFuture<?> job = checkBridgeOnlineJob;
            checkBridgeOnlineJob = null;
            if (job != null) {
                job.cancel(false);
            }
        }
        if (client != null) {
            client.close(callback);
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(NukiDeviceDiscoveryService.class);
    }

    void checkBridgeOnline(NukiHttpClient client) {
        checkBridgeOnline(client, false);
    }

    // Client identity distinguishes reconnects even when their bridge configuration is unchanged.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private void checkBridgeOnline(NukiHttpClient client, boolean firstCheck) {
        NukiBridgeConfiguration config;
        boolean initialize;
        synchronized (this) {
            if (!isCurrentClient(client) || checkingClient == client) {
                return;
            }
            checkingClient = client;
            config = this.config;
            initialize = firstCheck || getThing().getStatus() != ThingStatus.ONLINE;
        }

        try {
            BridgeInfoResponse info = client.getBridgeInfo();
            int status = info.getStatus();
            if (initialize && status == HttpStatus.OK_200 && config.manageCallbacks && isCurrentClient(client)) {
                manageNukiBridgeCallbacks(client);
            }

            synchronized (this) {
                if (!isCurrentClient(client)) {
                    return;
                }
                if (status == HttpStatus.OK_200) {
                    if (initialize) {
                        updateProperty(NukiBindingConstants.PROPERTY_FIRMWARE_VERSION, info.getFirmwareVersion());
                        updateProperty(NukiBindingConstants.PROPERTY_WIFI_FIRMWARE_VERSION,
                                info.getWifiFirmwareVersion());
                        updateProperty(NukiBindingConstants.PROPERTY_HARDWARE_ID,
                                Integer.toString(info.getHardwareId()));
                        updateProperty(NukiBindingConstants.PROPERTY_SERVER_ID, Integer.toString(info.getServerId()));
                        updateStatus(ThingStatus.ONLINE);
                    }
                } else if (initialize || status != HttpStatus.SERVICE_UNAVAILABLE_503) {
                    logger.debug("Nuki bridge [{}] returned HTTP {}", config.ip, status);
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, info.getMessage());
                }
            }
        } finally {
            synchronized (this) {
                if (checkingClient == client) {
                    checkingClient = null;
                }
            }
        }
    }

    private void manageNukiBridgeCallbacks(NukiHttpClient client) {
        String callback = callbackUrl;
        if (callback == null) {
            logger.debug("Cannot manage callbacks - no URL available");
            return;
        }

        BridgeCallbackListResponse response = client.getBridgeCallbackList();
        if (!response.isSuccess()) {
            logger.debug("Could not list callbacks for {}: {}", getThing().getUID(), response.getMessage());
            return;
        }
        List<BridgeApiCallbackListCallbackDto> callbacks = response.getCallbacks();
        List<Integer> callbacksToRemove = new ArrayList<>(3);

        // callback already registered - do nothing
        if (callbacks.stream().anyMatch(cb -> cb.getUrl().equals(callback))) {
            logger.debug("callbackUrl[{}] already exists on {}.", callback, getThing().getUID());
            return;
        }
        // delete callbacks for this bridge registered for different host
        String path = NukiLinkBuilder.callbackPath(getThing().getUID().getId()).build().toString();
        callbacks.stream().filter(cb -> cb.getUrl().endsWith(path)).map(BridgeApiCallbackListCallbackDto::getId)
                .forEach(callbacksToRemove::add);
        // delete callbacks for this bridge registered without bridgeId query (created by previous binding version)
        String urlWithoutQuery = UriBuilder.fromUri(callback).replaceQuery("").build().toString();
        callbacks.stream().filter(cb -> cb.getUrl().equals(urlWithoutQuery))
                .map(BridgeApiCallbackListCallbackDto::getId).forEach(callbacksToRemove::add);

        if (callbacks.size() - callbacksToRemove.size() == 3) {
            logger.debug("Already 3 callback URLs on {} - removing ID 0", getThing().getUID());
            callbacksToRemove.add(0);
        }

        for (int callbackId : callbacksToRemove) {
            BridgeCallbackRemoveResponse removed = client.getBridgeCallbackRemove(callbackId);
            if (removed.getStatus() == HttpStatus.OK_200) {
                logger.debug("Removed callback {} on {}", callbackId, getThing().getUID());
            }
        }

        BridgeCallbackAddResponse added = client.getBridgeCallbackAdd(callback);
        if (added.getStatus() == HttpStatus.OK_200) {
            logger.debug("Added callbackUrl[{}] on {}", callback, getThing().getUID());
        }
    }
}
