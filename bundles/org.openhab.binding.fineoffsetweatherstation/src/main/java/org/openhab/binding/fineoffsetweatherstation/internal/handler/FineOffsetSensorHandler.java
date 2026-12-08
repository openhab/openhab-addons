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
package org.openhab.binding.fineoffsetweatherstation.internal.handler;

import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.BatteryStatus;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link FineOffsetSensorHandler} keeps track of the signal and battery of the sensor attached to the gateway,
 * and mirrors the sensor's measured values onto dynamically created channels.
 *
 * <p>
 * All updates are made by the gateway's refresh job, so the Thing is never edited concurrently.
 *
 * @author Andreas Berger - Initial contribution
 * @author Christopher Smith - Channel labels, REFRESH, missing battery data
 */
@NonNullByDefault
public class FineOffsetSensorHandler extends BaseThingHandler {

    /** Static channels declared by the sensor thing-type; protected so the reconciler never removes them. */
    private static final Set<String> STATIC_CHANNEL_IDS = Set.of(
            FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_SIGNAL,
            FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_LOW_BATTERY,
            FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_LEVEL,
            FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_VOLTAGE);

    private final Logger logger = LoggerFactory.getLogger(FineOffsetSensorHandler.class);
    private final TranslationProvider translationProvider;
    private final LocaleProvider localeProvider;
    private final Bundle bundle;
    private final Map<ChannelUID, State> lastStates = new ConcurrentHashMap<>();
    /**
     * Number of consecutive polls a value may be missing before its channel is removed. A sensor that is briefly out
     * of reach must keep its channels; this spans about one sensor-list read at the default intervals, after which a
     * silent sensor is known to have no signal and its channels are kept anyway.
     */
    static final int SENSOR_MISSING_VALUE_REMOVAL_THRESHOLD = 60;

    private final DynamicChannelReconciler reconciler = new DynamicChannelReconciler(STATIC_CHANNEL_IDS,
            SENSOR_MISSING_VALUE_REMOVAL_THRESHOLD);

    private volatile boolean disposed;

    /** What the gateway last reported about the sensor, re-applied whenever the gateway comes back. */
    private enum DeviceState {
        ONLINE,
        NO_SIGNAL,
        GONE
    }

    private volatile @Nullable DeviceState deviceState;

    public FineOffsetSensorHandler(Thing thing, TranslationProvider translationProvider,
            LocaleProvider localeProvider) {
        super(thing);
        this.translationProvider = translationProvider;
        this.localeProvider = localeProvider;
        this.bundle = FrameworkUtil.getBundle(FineOffsetSensorHandler.class);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            State state = lastStates.get(channelUID);
            if (state != null) {
                super.updateState(channelUID, state);
            }
        }
    }

    @Override
    protected void updateState(ChannelUID channelUID, State state) {
        // remembered to answer REFRESH commands; the values are only ever read by the gateway's refresh job
        lastStates.put(channelUID, state);
        super.updateState(channelUID, state);
    }

    @Override
    public void initialize() {
        reconciler.reset();
        lastStates.clear();
        deviceState = null;
        disposed = false;
        applyStatus();
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        // unlike the default, do not go ONLINE when the gateway returns if the sensor itself has no signal or is gone
        if (!disposed) {
            applyStatus();
        }
    }

    /**
     * Sets the status from the gateway's status and what the gateway last reported about the sensor, so the sensor is
     * never ONLINE while its gateway is not. Synchronized because core notifies {@link #bridgeStatusChanged} on its own
     * thread while the gateway's refresh job reports the sensor: reading the state and setting the status must not
     * interleave.
     */
    private synchronized void applyStatus() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            updateStatus(ThingStatusDetail.BRIDGE_UNINITIALIZED);
        } else if (bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        } else {
            DeviceState state = deviceState;
            if (state == DeviceState.NO_SIGNAL) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.no-signal");
            } else if (state == DeviceState.GONE) {
                updateStatus(ThingStatusDetail.GONE, "@text/offline.sensor-gone");
            } else if (state == DeviceState.ONLINE) {
                updateStatus(ThingStatus.ONLINE);
            } else {
                // not reported by the gateway yet
                updateStatus(ThingStatus.UNKNOWN);
            }
        }
    }

    @Override
    public void dispose() {
        disposed = true;
    }

    public void updateSensorState(@Nullable SensorDevice sensorDevice) {
        if (disposed) {
            return;
        }
        if (sensorDevice == null) {
            // this only happens, if sensor data was read out correctly from the gateway, but the things' device
            // (sensor) is no longer part of the paired sensors
            deviceState = DeviceState.GONE;
            applyStatus();
            getThing().getChannels().forEach(c -> updateState(c.getUID(), UnDefType.UNDEF));
            return;
        }
        deviceState = sensorDevice.getSignal() == 0 ? DeviceState.NO_SIGNAL : DeviceState.ONLINE;
        applyStatus();
        updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_SIGNAL,
                new DecimalType(sensorDevice.getSignal()));
        BatteryStatus batteryStatus = sensorDevice.getBatteryStatus();
        if (!batteryStatus.isKnown()) {
            // the sensor reported no battery data (e.g. it is out of reach); this says nothing about which battery
            // channels it supports
            updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_LOW_BATTERY, UnDefType.UNDEF);
            updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_LEVEL, UnDefType.UNDEF);
            updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_VOLTAGE, UnDefType.UNDEF);
            return;
        }

        updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_LOW_BATTERY,
                OnOffType.from(batteryStatus.isLow()));
        Integer percentage = batteryStatus.getPercentage();
        // Which battery values a sensor reports depends on its type and on the protocol (e.g. the TCP protocol
        // reports a voltage, the HTTP API a level for the WH51), so only the channels with a value are kept. A
        // channel removed earlier is added again when its value becomes available, e.g. after a protocol change.
        if (percentage != null) {
            addChannelIfMissing(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_LEVEL,
                    DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_BATTERY_LEVEL);
            updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_LEVEL,
                    new DecimalType(new BigDecimal(percentage)));
        } else {
            removeChannelIfPresent(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_LEVEL);
        }
        Double voltage = batteryStatus.getVoltage();
        if (voltage != null) {
            addChannelIfMissing(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_VOLTAGE,
                    FineOffsetWeatherStationBindingConstants.CHANNEL_TYPE_BATTERY_VOLTAGE);
            updateState(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_VOLTAGE,
                    new QuantityType<>(voltage, Units.VOLT));
        } else {
            removeChannelIfPresent(FineOffsetWeatherStationBindingConstants.SENSOR_CHANNEL_BATTERY_VOLTAGE);
        }
    }

    private void addChannelIfMissing(String channelId, ChannelTypeUID channelTypeUID) {
        ThingHandlerCallback callback = getCallback();
        if (thing.getChannel(channelId) != null || callback == null) {
            return;
        }
        try {
            Channel channel = callback.createChannelBuilder(new ChannelUID(thing.getUID(), channelId), channelTypeUID)
                    .build();
            updateThing(editThing().withChannel(channel).build());
        } catch (IllegalArgumentException e) {
            logger.debug("cannot add channel {}: {}", channelId, e.getMessage());
        }
    }

    private void removeChannelIfPresent(String channelId) {
        Channel channel = thing.getChannel(channelId);
        if (channel != null) {
            updateThing(editThing().withoutChannels(channel).build());
        }
    }

    /**
     * Mirrors the sensor's measured values onto dynamic channels: creates channels that do not exist yet, updates the
     * state of existing ones, and removes a managed channel once its value has been absent for
     * {@link #SENSOR_MISSING_VALUE_REMOVAL_THRESHOLD} consecutive dispatches while the sensor has signal. Static
     * signal/battery channels are never affected. Called every poll by the gateway, with an empty collection when this
     * sensor reported nothing.
     */
    public void updateMeasuredValues(Collection<MeasuredValue> values) {
        if (disposed) {
            return;
        }
        // a sensor the gateway receives no signal from reports no values; that is no reason to remove its channels
        boolean countMissing = deviceState != DeviceState.NO_SIGNAL;
        DynamicChannelReconciler.Plan plan = reconciler.reconcile(values, thing.getChannels(),
                MeasuredValue::getChannelPrefix, this::createChannel, countMissing);
        Map<String, Channel> relabeled = addMissingLabels(values, thing.getChannels());
        if (plan.hasChannelChanges() || !relabeled.isEmpty()) {
            List<Channel> channels = new ArrayList<>();
            for (Channel channel : thing.getChannels()) {
                channels.add(relabeled.getOrDefault(channel.getUID().getId(), channel));
            }
            channels.addAll(plan.channelsToAdd);
            channels.removeAll(plan.channelsToRemove);
            updateThing(editThing().withChannels(channels).build());
        }
        plan.statesToPost.forEach(this::updateState);
    }

    /**
     * Sets the mirrored measurement channels to {@link UnDefType#UNDEF} when the gateway poll fails, so they do not
     * keep stale state. The static signal/battery channels are left untouched (they are polled separately), and the
     * reconciler is deliberately not run, so a poll failure does not advance the missing-value removal debounce.
     */
    public void markMeasuredValuesUndefined() {
        if (disposed) {
            return;
        }
        for (Channel channel : thing.getChannels()) {
            if (!STATIC_CHANNEL_IDS.contains(channel.getUID().getId())) {
                updateState(channel.getUID(), UnDefType.UNDEF);
            }
        }
    }

    private @Nullable Channel createChannel(MeasuredValue value) {
        ChannelTypeUID channelTypeId = value.getChannelTypeUID();
        if (channelTypeId == null) {
            logger.debug("cannot create channel for {}", value.getDebugName());
            return null;
        }
        ThingHandlerCallback callback = getCallback();
        if (callback == null) {
            return null;
        }
        // the callback applies the channel type's item type, tags and defaults
        ChannelBuilder builder;
        try {
            builder = callback.createChannelBuilder(new ChannelUID(thing.getUID(), value.getChannelPrefix()),
                    channelTypeId);
        } catch (IllegalArgumentException e) {
            logger.debug("cannot create channel for {}: {}", value.getDebugName(), e.getMessage());
            return null;
        }
        String label = channelLabel(value);
        if (label != null) {
            builder.withLabel(label);
        }
        return builder.build();
    }

    /**
     * Several values of one sensor share a channel type (e.g. the current and the 24-hour PM2.5 of a WH45), so the
     * channel type's label alone would be ambiguous; the gateway's per-value labels are reused.
     */
    private @Nullable String channelLabel(MeasuredValue value) {
        return translationProvider.getText(bundle,
                THING_TYPE_GATEWAY.getId() + ".dynamic-channel." + value.getChannelPrefix() + ".label", null,
                localeProvider.getLocale(), value.getChannelNumber());
    }

    /**
     * Channels created by earlier versions of the binding have no label; rebuilds them with one.
     *
     * @return the rebuilt channels by channel ID
     */
    private Map<String, Channel> addMissingLabels(Collection<MeasuredValue> values, List<Channel> currentChannels) {
        Map<String, Channel> currentById = new HashMap<>();
        for (Channel channel : currentChannels) {
            currentById.put(channel.getUID().getId(), channel);
        }
        Map<String, Channel> relabeled = new HashMap<>();
        for (MeasuredValue value : values) {
            Channel existing = currentById.get(value.getChannelPrefix());
            if (existing == null || existing.getLabel() != null) {
                continue;
            }
            String label = channelLabel(value);
            if (label != null) {
                relabeled.put(value.getChannelPrefix(), ChannelBuilder.create(existing).withLabel(label).build());
            }
        }
        return relabeled;
    }
}
