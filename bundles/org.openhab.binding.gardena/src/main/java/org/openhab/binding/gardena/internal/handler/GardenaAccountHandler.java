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
package org.openhab.binding.gardena.internal.handler;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.gardena.internal.GardenaBindingConstants;
import org.openhab.binding.gardena.internal.GardenaSmart;
import org.openhab.binding.gardena.internal.GardenaSmartEventListener;
import org.openhab.binding.gardena.internal.GardenaSmartImpl;
import org.openhab.binding.gardena.internal.config.GardenaConfig;
import org.openhab.binding.gardena.internal.discovery.GardenaDeviceDiscoveryService;
import org.openhab.binding.gardena.internal.exception.GardenaException;
import org.openhab.binding.gardena.internal.model.dto.Device;
import org.openhab.binding.gardena.internal.util.UidUtils;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link GardenaAccountHandler} is the handler for a Gardena smart system access and connects it to the framework.
 *
 * @author Gerhard Riegler - Initial contribution
 * @author Leo Siepel - Credential-aware connection backoff
 */
@NonNullByDefault
public class GardenaAccountHandler extends BaseBridgeHandler implements GardenaSmartEventListener {
    private final Logger logger = LoggerFactory.getLogger(GardenaAccountHandler.class);

    // timing constants
    private static final Duration REINITIALIZE_DELAY_SECONDS = Duration.ofSeconds(120);
    private static final Duration REINITIALIZE_DELAY_MINUTES_BACK_OFF = Duration.ofMinutes(15).plusSeconds(10);
    private static final Duration REINITIALIZE_DELAY_HOURS_LIMIT_EXCEEDED = Duration.ofHours(24).plusSeconds(10);
    private static final String API_CALL_SUPPRESSION_ACCESS_DENIED = "apiCallSuppressionAccessDenied";

    // assets
    private @Nullable GardenaDeviceDiscoveryService discoveryService;
    private volatile @Nullable GardenaSmart gardenaSmart;
    private final HttpClientFactory httpClientFactory;
    private final WebSocketFactory webSocketFactory;
    private final TimeZoneProvider timeZoneProvider;

    private final Object reInitializationLock = new Object();
    private @Nullable ScheduledFuture<?> reInitializationTask;
    private @Nullable GardenaConfig lastConfig;
    private boolean active;
    private @Nullable ApiCallSuppression apiCallSuppression;

    private record ApiCallSuppression(Instant until, boolean accessDenied) {
        Duration remaining() {
            Duration remaining = Duration.between(Instant.now(), until);
            return remaining.isNegative() ? Duration.ZERO : remaining;
        }
    }

    public GardenaAccountHandler(Bridge bridge, HttpClientFactory httpClientFactory, WebSocketFactory webSocketFactory,
            TimeZoneProvider timeZoneProvider) {
        super(bridge);
        this.httpClientFactory = httpClientFactory;
        this.webSocketFactory = webSocketFactory;
        this.timeZoneProvider = timeZoneProvider;
    }

    private @Nullable ApiCallSuppression loadApiCallSuppression() {
        Map<String, String> properties = getThing().getProperties();
        try {
            Instant until = Instant
                    .parse(properties.getOrDefault(GardenaBindingConstants.API_CALL_SUPPRESSION_UNTIL, ""));
            return new ApiCallSuppression(until,
                    Boolean.parseBoolean(properties.get(API_CALL_SUPPRESSION_ACCESS_DENIED)));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void setApiCallSuppression(@Nullable ApiCallSuppression suppression) {
        Thing thing = getThing();
        thing.setProperty(GardenaBindingConstants.API_CALL_SUPPRESSION_UNTIL,
                suppression == null ? null : suppression.until().toString());
        thing.setProperty(API_CALL_SUPPRESSION_ACCESS_DENIED,
                suppression != null && suppression.accessDenied() ? Boolean.TRUE.toString() : null);
        apiCallSuppression = suppression;
    }

    @Override
    public void initialize() {
        logger.debug("Initializing Gardena account '{}'", getThing().getUID().getId());
        GardenaConfig config = getConfigAs(GardenaConfig.class);
        ApiCallSuppression suppression;
        synchronized (reInitializationLock) {
            GardenaConfig previousConfig = lastConfig;
            if (previousConfig == null) {
                apiCallSuppression = loadApiCallSuppression();
            } else if (!Objects.equals(previousConfig.getApiKey(), config.getApiKey())
                    || !Objects.equals(previousConfig.getApiSecret(), config.getApiSecret())) {
                setApiCallSuppression(null);
            }
            lastConfig = config;
            active = true;
            suppression = apiCallSuppression;
            if (suppression == null || suppression.remaining().isZero()) {
                scheduleReinitialize(config, Duration.ZERO);
                return;
            }
        }
        updateSuppressionStatus(suppression);
        synchronized (reInitializationLock) {
            if (isCurrentInitialization(config)) {
                scheduleReinitialize(config, suppression.remaining());
            }
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private boolean isCurrentInitialization(GardenaConfig config) {
        // A fresh snapshot identifies each initialization, including reinitializations with identical settings.
        return active && lastConfig == config;
    }

    public void setDiscoveryService(GardenaDeviceDiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    private void updateSuppressionStatus(ApiCallSuppression suppression) {
        Instant until = suppression.until();
        ZoneId zone = timeZoneProvider.getTimeZone();
        boolean isToday = LocalDate.now(zone).equals(LocalDate.ofInstant(until, zone));
        DateTimeFormatter formatter = isToday ? DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)
                : DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM);
        String key = suppression.accessDenied() ? "accounthandler.access-denied-waiting-until-to-reconnect"
                : "accounthandler.waiting-until-to-reconnect";
        ThingStatusDetail detail = suppression.accessDenied() ? ThingStatusDetail.CONFIGURATION_ERROR
                : ThingStatusDetail.COMMUNICATION_ERROR;
        updateStatus(detail, "@text/" + key + " [\"" + formatter.format(ZonedDateTime.ofInstant(until, zone)) + "\"]");
    }

    /**
     * Initializes the GardenaSmart account.
     * This method is called on a background thread.
     */
    private synchronized void initializeGardena(GardenaConfig config) {
        synchronized (reInitializationLock) {
            if (!isCurrentInitialization(config)) {
                return;
            }
        }
        try {
            String apiKey = config.getApiKey();
            logger.debug("Loaded Gardena config (timeout={}, apiKeySet={})", config.getConnectionTimeout(),
                    apiKey != null && !apiKey.isBlank());
            GardenaSmart smart = new GardenaSmartImpl(getThing().getUID(), config, this, scheduler, httpClientFactory,
                    webSocketFactory);
            boolean current;
            synchronized (reInitializationLock) {
                current = isCurrentInitialization(config);
                if (current) {
                    gardenaSmart = smart;
                }
            }
            if (!current) {
                smart.dispose();
                return;
            }
            final GardenaDeviceDiscoveryService discoveryService = this.discoveryService;
            if (discoveryService != null) {
                discoveryService.startScan(null);
                discoveryService.waitForScanFinishing();
            }
            synchronized (reInitializationLock) {
                if (!isCurrentInitialization(config)) {
                    return;
                }
                setApiCallSuppression(null);
            }
            updateStatus(ThingStatus.ONLINE);
        } catch (GardenaException ex) {
            logger.debug("Initializing Gardena account '{}' failed: {}", getThing().getUID().getId(), ex.getMessage());
            int status = ex.getStatus();
            // The token endpoint can return 400, and the Gardena API can return 401 or 403.
            boolean accessDenied = status == HttpStatus.BAD_REQUEST_400 || status == HttpStatus.UNAUTHORIZED_401
                    || status == HttpStatus.FORBIDDEN_403;
            ApiCallSuppression suppression;
            synchronized (reInitializationLock) {
                if (!isCurrentInitialization(config)) {
                    return;
                }
                Duration delay;
                if (status <= 0) {
                    delay = REINITIALIZE_DELAY_SECONDS;
                } else if (status == HttpStatus.TOO_MANY_REQUESTS_429) {
                    delay = REINITIALIZE_DELAY_HOURS_LIMIT_EXCEEDED;
                } else {
                    ApiCallSuppression previousSuppression = apiCallSuppression;
                    Duration remaining = previousSuppression == null ? Duration.ZERO : previousSuppression.remaining();
                    delay = remaining.plus(REINITIALIZE_DELAY_MINUTES_BACK_OFF);
                }
                suppression = new ApiCallSuppression(Instant.now().plus(delay), accessDenied);
                setApiCallSuppression(suppression);
                scheduleReinitialize(config, delay);
            }
            updateSuppressionStatus(suppression);
            disposeGardena();
        }
    }

    private void scheduleReinitialize(GardenaConfig config, Duration delay) {
        ScheduledFuture<?> reInitializationTask = this.reInitializationTask;
        if (reInitializationTask != null) {
            reInitializationTask.cancel(false);
        }
        this.reInitializationTask = scheduler.schedule(() -> initializeGardena(config), delay.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    @Override
    public void dispose() {
        super.dispose();
        synchronized (reInitializationLock) {
            active = false;
            ScheduledFuture<?> reInitializeTask = this.reInitializationTask;
            if (reInitializeTask != null) {
                reInitializeTask.cancel(true);
            }
            this.reInitializationTask = null;
        }
        disposeGardena();
    }

    /**
     * Disposes the GardenaSmart account.
     */
    private void disposeGardena() {
        logger.debug("Disposing Gardena account '{}'", getThing().getUID().getId());
        GardenaSmart smart;
        synchronized (reInitializationLock) {
            smart = gardenaSmart;
            gardenaSmart = null;
        }
        final GardenaDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.stopScan();
        }
        if (smart != null) {
            smart.dispose();
        }
    }

    /**
     * Returns the Gardena smart system implementation.
     */
    public @Nullable GardenaSmart getGardenaSmart() {
        return gardenaSmart;
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(GardenaDeviceDiscoveryService.class);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // nothing to do here because the thing has no channels
    }

    @Override
    public void onDeviceUpdated(Device device) {
        for (ThingUID thingUID : UidUtils.getThingUIDs(device, getThing())) {
            final Thing gardenaThing = getThing().getThing(thingUID);
            if (gardenaThing == null) {
                logger.debug("No thing exists for thingUID:{}", thingUID);
                continue;
            }
            final ThingHandler thingHandler = gardenaThing.getHandler();
            if (!(thingHandler instanceof GardenaThingHandler gardenaThingHandler)) {
                logger.debug("Handler for thingUID:{} is not a 'GardenaThingHandler' ({})", thingUID, thingHandler);
                continue;
            }
            try {
                gardenaThingHandler.updateProperties(device);
                for (Channel channel : gardenaThing.getChannels()) {
                    gardenaThingHandler.updateChannel(channel.getUID());
                }
                gardenaThingHandler.updateStatus(device);
            } catch (GardenaException ex) {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, ex.getMessage());
            } catch (AccountHandlerNotAvailableException ignore) {
            }
        }
    }

    @Override
    public void onNewDevice(Device device) {
        final GardenaDeviceDiscoveryService discoveryService = this.discoveryService;
        if (discoveryService != null) {
            discoveryService.deviceDiscovered(device);
        }
        onDeviceUpdated(device);
    }

    @Override
    public void onError() {
        Duration delay = REINITIALIZE_DELAY_SECONDS;
        ApiCallSuppression suppression;
        synchronized (reInitializationLock) {
            GardenaConfig config = lastConfig;
            if (!active || config == null) {
                return;
            }
            suppression = new ApiCallSuppression(Instant.now().plus(delay), false);
            setApiCallSuppression(suppression);
            scheduleReinitialize(config, delay);
        }
        updateSuppressionStatus(suppression);
        disposeGardena();
    }
}
