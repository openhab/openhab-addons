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

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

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
 */
@NonNullByDefault
public class NukiBridgeHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(NukiBridgeHandler.class);
    private static final int JOB_INTERVAL = 600;
    /** Time limit of requests made while disposing, which must not block the framework for long */
    private static final int DISPOSE_REQUEST_TIMEOUT_SECONDS = 2;

    private final HttpClient httpClient;
    @Nullable
    private NukiLinkBuilder linkBuilder;
    @Nullable
    private NukiHttpClient nukiHttpClient;
    @Nullable
    private final String callbackUrl;
    @Nullable
    private ScheduledFuture<?> checkBridgeOnlineJob;
    private NukiBridgeConfiguration config = new NukiBridgeConfiguration();
    /** Client of the initialization which is running, if any */
    private final AtomicReference<@Nullable NukiHttpClient> initializing = new AtomicReference<>();

    public NukiBridgeHandler(Bridge bridge, HttpClient httpClient, @Nullable String callbackUrl) {
        super(bridge);
        logger.debug("Instantiating NukiBridgeHandler({}, {}, {})", bridge, httpClient, callbackUrl);
        this.callbackUrl = callbackUrl;
        this.httpClient = httpClient;
    }

    public @Nullable NukiHttpClient getNukiHttpClient() {
        return this.nukiHttpClient;
    }

    public void withHttpClient(Consumer<NukiHttpClient> consumer) {
        withHttpClient(this.nukiHttpClient, client -> {
            consumer.accept(client);
            return null;
        }, null);
    }

    protected void withHttpClient(@Nullable NukiHttpClient client, Consumer<NukiHttpClient> consumer) {
        withHttpClient(client, c -> {
            consumer.accept(c);
            return null;
        }, null);
    }

    protected <@Nullable U> @Nullable U withHttpClient(@Nullable NukiHttpClient client,
            Function<NukiHttpClient, U> consumer, @Nullable U defaultValue) {
        if (client == null) {
            logger.warn("Nuki HTTP client is null. This is a bug in Nuki Binding, please report it",
                    new IllegalStateException());
            return defaultValue;
        } else {
            try {
                return consumer.apply(client);
            } catch (CancellationException e) {
                // the handler is being disposed, the result is not needed and the status must not be updated
                logger.debug("Request to Bridge[{}] was cancelled", this.config.ip);
                return defaultValue;
            }
        }
    }

    @Override
    public void initialize() {
        this.config = getConfigAs(NukiBridgeConfiguration.class);
        String ip = config.ip;
        Integer port = config.port;
        String apiToken = config.apiToken;

        if (ip == null || port == null) {
            logger.debug("NukiBridgeHandler[{}] is not initializable, IP setting is unset in the configuration!",
                    getThing().getUID());
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "IP setting is unset");
        } else if (apiToken == null || apiToken.isBlank()) {
            logger.debug("NukiBridgeHandler[{}] is not initializable, apiToken setting is unset in the configuration!",
                    getThing().getUID());
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "apiToken setting is unset");
        } else {
            NukiLinkBuilder builder = new NukiLinkBuilder(ip, port, apiToken, this.config.secureToken);
            linkBuilder = builder;
            NukiHttpClient client = nukiHttpClient = new NukiHttpClient(httpClient, builder, config.timeout);
            scheduler.execute(() -> initializeHandler(client));
            checkBridgeOnlineJob = scheduler.scheduleWithFixedDelay(() -> this.checkBridgeOnline(client), JOB_INTERVAL,
                    JOB_INTERVAL, TimeUnit.SECONDS);
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("handleCommand({}, {}) for Bridge[{}] not implemented!", channelUID, command, this.config.ip);
    }

    @Override
    public void dispose() {
        logger.debug("dispose() for Bridge[{}].", getThing().getUID());
        ScheduledFuture<?> job = checkBridgeOnlineJob;
        if (job != null) {
            job.cancel(true);
        }
        checkBridgeOnlineJob = null;

        // Nothing may use the client from now on, so that no request can delay the callback unregistration. The
        // Bridge handles one request at a time, so the running request has to be aborted too.
        NukiHttpClient client = nukiHttpClient;
        if (client != null) {
            client.close();
        }

        NukiLinkBuilder builder = linkBuilder;
        if (builder != null && this.config.manageCallbacks) {
            // The client of this handler is shut down, so the cleanup uses its own one. It has a short timeout, as the
            // cleanup is only best-effort and must not block the disposal for long.
            try (NukiHttpClient cleanupClient = new NukiHttpClient(httpClient, builder,
                    DISPOSE_REQUEST_TIMEOUT_SECONDS)) {
                unregisterCallback(cleanupClient);
            }
        }
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(NukiDeviceDiscoveryService.class);
    }

    /**
     * Initializes the handler, unless an initialization is already running. That one does the same work, so a second
     * run would only repeat the requests and could register the callback twice.
     */
    private void initializeHandler(NukiHttpClient httpClient) {
        if (!startInitialization(httpClient)) {
            return;
        }
        try {
            initializeHandlerInternal(httpClient);
        } finally {
            initializing.compareAndSet(httpClient, null);
        }
    }

    private boolean startInitialization(NukiHttpClient client) {
        while (true) {
            NukiHttpClient running = initializing.get();
            // The initialization of a closed client is being aborted, it must not hold up the one of its successor
            if (running != null && !running.isClosed()) {
                logger.debug("Initialization of Bridge[{}] is already running", this.config.ip);
                return false;
            }
            if (initializing.compareAndSet(running, client)) {
                return true;
            }
        }
    }

    private void initializeHandlerInternal(NukiHttpClient httpClient) {
        withHttpClient(httpClient, client -> {
            BridgeInfoResponse bridgeInfoResponse = client.getBridgeInfo();
            if (bridgeInfoResponse.getStatus() == HttpStatus.OK_200) {
                if (!client.runIfOpen(() -> {
                    updateProperty(NukiBindingConstants.PROPERTY_FIRMWARE_VERSION,
                            bridgeInfoResponse.getFirmwareVersion());
                    updateProperty(NukiBindingConstants.PROPERTY_WIFI_FIRMWARE_VERSION,
                            bridgeInfoResponse.getWifiFirmwareVersion());
                    updateProperty(NukiBindingConstants.PROPERTY_HARDWARE_ID,
                            Integer.toString(bridgeInfoResponse.getHardwareId()));
                    updateProperty(NukiBindingConstants.PROPERTY_SERVER_ID,
                            Integer.toString(bridgeInfoResponse.getServerId()));
                })) {
                    return;
                }
                if (this.config.manageCallbacks) {
                    manageNukiBridgeCallbacks(httpClient);
                }
                if (client.isClosed()) {
                    return;
                }
                logger.debug("Bridge[{}] responded with status[{}]. Switching the bridge online.", this.config.ip,
                        bridgeInfoResponse.getStatus());
                client.runIfOpen(() -> updateStatus(ThingStatus.ONLINE));
            } else {
                logger.debug("Bridge[{}] responded with status[{}]. Switching the bridge offline!", this.config.ip,
                        bridgeInfoResponse.getStatus());
                client.runIfOpen(
                        () -> updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, bridgeInfoResponse.getMessage()));
            }
        });
    }

    public void checkBridgeOnline() {
        NukiHttpClient client = this.nukiHttpClient;
        if (client == null) {
            // the Bridge is not configured, so there is nothing to check
            logger.debug("Bridge[{}] has no client, not checking it", this.config.ip);
            return;
        }
        checkBridgeOnline(client);
    }

    private void checkBridgeOnline(NukiHttpClient httpClient) {
        logger.debug("checkBridgeOnline():bridgeIp[{}] status[{}]", this.config.ip, getThing().getStatus());
        if (getThing().getStatus().equals(ThingStatus.ONLINE)) {
            withHttpClient(httpClient, client -> {
                logger.debug("Requesting BridgeInfo to ensure Bridge[{}] is online.", this.config.ip);
                BridgeInfoResponse bridgeInfoResponse = client.getBridgeInfo();
                if (client.isClosed()) {
                    return;
                }
                int status = bridgeInfoResponse.getStatus();
                if (status == HttpStatus.OK_200) {
                    logger.debug("Bridge[{}] responded with status[{}]. Bridge is online.", this.config.ip, status);
                } else if (status == HttpStatus.SERVICE_UNAVAILABLE_503) {
                    logger.debug(
                            "Bridge[{}] responded with status[{}]. REST service seems to be busy but Bridge is online.",
                            this.config.ip, status);
                } else {
                    logger.debug("Bridge[{}] responded with status[{}]. Switching the bridge offline!", this.config.ip,
                            status);
                    client.runIfOpen(
                            () -> updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, bridgeInfoResponse.getMessage()));
                }
            });
        } else {
            initializeHandler(httpClient);
        }
    }

    private @Nullable List<BridgeApiCallbackListCallbackDto> listCallbacks(NukiHttpClient client) {
        BridgeCallbackListResponse bridgeCallbackListResponse = client.getBridgeCallbackList();
        if (bridgeCallbackListResponse.isSuccess()) {
            return bridgeCallbackListResponse.getCallbacks();
        } else {
            logger.debug("Failed to list callbacks for Bridge[{}] - status {}, message {}", this.config.ip,
                    bridgeCallbackListResponse.getStatus(), bridgeCallbackListResponse.getMessage());
            return null;
        }
    }

    /**
     * Finds callbacks which were registered by this openHAB instance but are not usable anymore.
     *
     * @param callbacks Callbacks registered on the Bridge
     * @param callbackUrl URL which is going to be registered
     * @return IDs of callbacks to be removed, never including a callback with exactly the given URL
     */
    static List<Integer> findStaleCallbackIds(List<BridgeApiCallbackListCallbackDto> callbacks, String callbackUrl) {
        // The query of the URL identifies this openHAB instance, so the same path and query on a different host is
        // a callback of this instance registered with an address it no longer has. Derived from the URL being
        // registered, so that it cannot get out of sync with the identifier used when creating it.
        URI uri = URI.create(callbackUrl);
        String pathAndQuery = uri.getRawPath() + "?" + uri.getRawQuery();
        // registered without query by previous binding version
        String urlWithoutQuery = UriBuilder.fromUri(callbackUrl).replaceQuery("").build().toString();

        return callbacks.stream().filter(cb -> !cb.getUrl().equals(callbackUrl))
                .filter(cb -> cb.getUrl().endsWith(pathAndQuery) || cb.getUrl().equals(urlWithoutQuery))
                .map(BridgeApiCallbackListCallbackDto::getId).toList();
    }

    private void manageNukiBridgeCallbacks(NukiHttpClient httpClient) {
        String callback = callbackUrl;
        if (callback == null) {
            logger.debug("Cannot manage callbacks - no URL available");
            return;
        }

        logger.debug("manageNukiBridgeCallbacks() for Bridge[{}].", this.config.ip);

        List<BridgeApiCallbackListCallbackDto> callbacks = withHttpClient(httpClient, this::listCallbacks, null);
        if (callbacks == null) {
            return;
        }

        // callback already registered - do nothing
        if (callbacks.stream().anyMatch(cb -> cb.getUrl().equals(callback))) {
            logger.debug("callbackUrl[{}] already existing on Bridge[{}].", callbackUrl, this.config.ip);
            return;
        }

        List<Integer> callbacksToRemove = new ArrayList<>(findStaleCallbackIds(callbacks, callback));

        if (callbacks.size() - callbacksToRemove.size() >= 3) {
            logger.debug("Already 3 callback URLs existing on Bridge[{}] - Removing ID 0!", this.config.ip);
            callbacksToRemove.add(0);
        }

        callbacksToRemove.forEach(callbackId -> {
            withHttpClient(httpClient, client -> {
                BridgeCallbackRemoveResponse bridgeCallbackRemoveResponse = client.getBridgeCallbackRemove(callbackId);
                if (bridgeCallbackRemoveResponse.getStatus() == HttpStatus.OK_200) {
                    logger.debug("Successfully removed callbackUrl[{}] on Bridge[{}]!", callback, this.config.ip);
                }
            });
        });

        withHttpClient(httpClient, client -> {
            logger.debug("Adding callbackUrl[{}] to Bridge[{}]!", callbackUrl, this.config.ip);
            BridgeCallbackAddResponse bridgeCallbackAddResponse = client.getBridgeCallbackAdd(callback);
            if (bridgeCallbackAddResponse.getStatus() == HttpStatus.OK_200) {
                logger.debug("Successfully added callbackUrl[{}] on Bridge[{}]!", callback, this.config.ip);
            }
        });
    }

    /**
     * Removes the callback of this handler from the Bridge.
     *
     * @param client Client to use, not the one of this handler as that is already shut down when disposing
     */
    private void unregisterCallback(NukiHttpClient client) {
        String callback = callbackUrl;
        if (callback == null) {
            return;
        }

        try {
            List<BridgeApiCallbackListCallbackDto> callbacks = listCallbacks(client);
            if (callbacks != null) {
                callbacks.stream().filter(cb -> cb.getUrl().equals(callback))
                        .map(BridgeApiCallbackListCallbackDto::getId).forEach(client::getBridgeCallbackRemove);
            }
        } catch (CancellationException e) {
            // the thread disposing this handler was interrupted
            logger.debug("Unregistering callback from Bridge[{}] was cancelled", this.config.ip);
        }
    }
}
