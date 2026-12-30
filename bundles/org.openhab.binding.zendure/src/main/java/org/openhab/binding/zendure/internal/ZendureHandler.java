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
package org.openhab.binding.zendure.internal;

import static org.openhab.binding.zendure.internal.ZendureBindingConstants.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.zendure.internal.api.ZendureClient;
import org.openhab.binding.zendure.internal.api.ZendureException;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ZendureHandler} polls a SolarFlow device, updates the channels and writes changed settings.
 * All requests to the device are done one after the other.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
public class ZendureHandler extends BaseThingHandler {

    /** Short disturbances of the Wi-Fi are bridged by keeping the last values until this many polls failed. */
    static final int MAX_FAILED_POLLS = 3;

    /** Time a device gets to apply written properties before they are read back. */
    private static final int READ_BACK_DELAY_SECONDS = 1;

    private final Logger logger = LoggerFactory.getLogger(ZendureHandler.class);
    private final ZendureClient client;

    /** Replaced on every initialization, so a poll that is still running notices that its result is obsolete. */
    private volatile @Nullable ZendureConfiguration config;
    private volatile Map<String, State> lastStates = Map.of();
    /** Missing as long as the device is offline. */
    private volatile @Nullable ZendureReportDTO lastReport;
    private volatile int failedPolls;
    private volatile @Nullable ScheduledFuture<?> readBackJob;
    private volatile @Nullable ScheduledExecutorService executor;

    public ZendureHandler(Thing thing, ZendureClient client) {
        super(thing);
        this.client = client;
    }

    @Override
    public void initialize() {
        ZendureConfiguration config = getConfigAs(ZendureConfiguration.class);
        if (config.hostname.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.no-hostname");
            return;
        }
        if (config.refreshInterval < 1) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.conf-error.invalid-refresh-interval");
            return;
        }
        failedPolls = 0;
        lastStates = Map.of();
        lastReport = null;
        this.config = config;
        updateStatus(ThingStatus.UNKNOWN);
        ScheduledExecutorService executor = ThreadPoolManager.getPoolBasedSequentialScheduledExecutorService(BINDING_ID,
                thing.getUID().getAsString());
        this.executor = executor;
        executor.scheduleWithFixedDelay(this::poll, 0, config.refreshInterval, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        config = null;
        ScheduledExecutorService executor = this.executor;
        if (executor != null) {
            executor.shutdownNow();
            this.executor = null;
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            State state = lastStates.get(channelUID.getId());
            if (state != null) {
                updateState(channelUID, state);
            }
        } else {
            ZendureConfiguration config = this.config;
            ScheduledExecutorService executor = this.executor;
            if (config != null && executor != null) {
                executor.execute(() -> write(config, channelUID, command));
            }
        }
    }

    private void write(ZendureConfiguration config, ChannelUID channelUID, Command command) {
        ZendureReportDTO report = lastReport;
        if (!config.equals(this.config)) {
            return;
        }
        if (report == null || report.sn == null) {
            logger.debug("Ignoring command {} for {}, the device is not online", command, channelUID);
            return;
        }
        Map<String, Integer> properties = ZendureCommandConverter.convert(channelUID.getId(), command,
                report.properties);
        if (properties == null) {
            logger.warn("Command {} is not valid for {}", command, channelUID);
            return;
        }
        try {
            logger.debug("Writing {} to {}", properties, thing.getUID());
            client.writeProperties(config.hostname, config.port, report.sn, properties);
        } catch (ZendureException e) {
            logger.debug("Command {} for {} failed: {}", command, channelUID, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        scheduleReadBack(config);
    }

    private void scheduleReadBack(ZendureConfiguration config) {
        ScheduledFuture<?> readBackJob = this.readBackJob;
        if (readBackJob != null) {
            readBackJob.cancel(false);
        }
        ScheduledExecutorService executor = this.executor;
        if (executor != null && config.equals(this.config)) {
            this.readBackJob = executor.schedule(this::poll, READ_BACK_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    void poll() {
        ZendureConfiguration config = this.config;
        if (config == null) {
            return;
        }
        try {
            ZendureReportDTO report = client.getReport(config.hostname, config.port);
            if (config.equals(this.config)) {
                handleReport(report);
            }
        } catch (ZendureException e) {
            if (config.equals(this.config)) {
                handleFailure(e);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void handleReport(ZendureReportDTO report) {
        failedPolls = 0;
        List<ZendureReportDTO.Pack> packs = report.packData;
        addPackChannels(packs == null ? 0 : packs.size());
        updateDeviceProperties(report);
        updateStatus(ThingStatus.ONLINE);

        Map<String, State> states = ZendureStateConverter.convert(report);
        lastReport = report;
        lastStates = states;
        updateChannels(states);
    }

    private void handleFailure(ZendureException e) {
        failedPolls++;
        logger.debug("Poll {} of {} failed: {}", failedPolls, thing.getUID(), e.getMessage(), e);
        if (thing.getStatus() == ThingStatus.ONLINE && failedPolls < MAX_FAILED_POLLS) {
            return;
        }
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
        lastReport = null;
        lastStates = Map.of();
        updateChannels(lastStates);
    }

    private void updateChannels(Map<String, State> states) {
        for (Channel channel : thing.getChannels()) {
            ChannelUID channelUID = channel.getUID();
            updateState(channelUID, states.getOrDefault(channelUID.getId(), UnDefType.UNDEF));
        }
    }

    private void updateDeviceProperties(ZendureReportDTO report) {
        Map<String, String> properties = new HashMap<>();
        if (report.sn != null) {
            properties.put(Thing.PROPERTY_SERIAL_NUMBER, report.sn);
        }
        if (report.product != null) {
            properties.put(PROPERTY_PRODUCT, report.product);
        }
        if (!thing.getProperties().entrySet().containsAll(properties.entrySet())) {
            updateProperties(properties);
        }
    }

    /** Adds the channels of new packs. Channels are never removed, as a report may temporarily contain fewer packs. */
    private void addPackChannels(int packCount) {
        ThingHandlerCallback callback = getCallback();
        if (callback == null) {
            return;
        }
        List<Channel> newChannels = new ArrayList<>();
        for (int i = 1; i <= packCount; i++) {
            String group = GROUP_PACK_PREFIX + i;
            if (thing.getChannelsOfGroup(group).isEmpty()) {
                for (ChannelBuilder builder : callback.createChannelBuilders(new ChannelGroupUID(thing.getUID(), group),
                        CHANNEL_GROUP_TYPE_PACK)) {
                    Channel channel = builder.build();
                    String label = channel.getLabel();
                    newChannels.add(ChannelBuilder.create(channel).withLabel("Pack " + i + " " + label).build());
                }
            }
        }
        if (!newChannels.isEmpty()) {
            List<Channel> channels = new ArrayList<>(thing.getChannels());
            channels.addAll(newChannels);
            updateThing(editThing().withChannels(channels).build());
        }
    }
}
