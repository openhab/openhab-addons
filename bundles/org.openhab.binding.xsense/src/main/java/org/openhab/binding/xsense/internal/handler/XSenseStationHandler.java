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
package org.openhab.binding.xsense.internal.handler;

import static org.openhab.binding.xsense.internal.XSenseBindingConstants.CHANNEL_PATH;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.xsense.internal.XSenseBindingConstants;
import org.openhab.binding.xsense.internal.api.XSenseDtoUtil;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Device;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.config.XSenseStationConfiguration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link XSenseStationHandler} represents an X-Sense base station (SBS50). It receives the
 * station state from the home handler and propagates the attached device list to its sensor
 * child handlers.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseStationHandler extends BaseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(XSenseStationHandler.class);

    // Written in initialize(), read via getStationSn() from the home handler's update path
    private volatile XSenseStationConfiguration config = new XSenseStationConfiguration();
    private final XSenseChannelState channelState = new XSenseChannelState();
    private final XSenseChannelLabeler labeler = new XSenseChannelLabeler();

    public XSenseStationHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    public void initialize() {
        config = getConfigAs(XSenseStationConfiguration.class);
        if (config.stationSn.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error-station-sn");
            return;
        }
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getStatus() == ThingStatus.OFFLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        requestRefresh();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            channelState.invalidate(channelUID.getId());
            requestRefresh();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            // An incomplete inventory doesn't update this thing, so the outdated status is cleared here
            if (getThing().getStatusInfo().getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE) {
                updateStatus(ThingStatus.UNKNOWN);
            }
            requestRefresh();
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    public String getStationSn() {
        return config.stationSn;
    }

    /**
     * Requests an inventory refresh via the home handler.
     */
    public void requestRefresh() {
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof XSenseHomeHandler homeHandler) {
            homeHandler.requestRefresh();
        }
    }

    /**
     * Applies the current inventory data to this thing: status, properties, path channel and
     * propagation to child sensor handlers. This is the single state-application entry point for
     * the station level, called by the home handler after each inventory poll.
     *
     * @param station the station data, or null when the station is no longer part of the home
     * @param homePath the hierarchy path of the home this station belongs to
     */
    public void updateFromInventory(@Nullable Station station, XSensePath homePath) {
        if (station == null) {
            updateStatus(ThingStatusDetail.GONE, "@text/offline.station-not-found");
            return;
        }
        XSensePath path = homePath.withStation(config.stationSn, station.stationName);
        updateProperties(station, path);
        applyChannelLabels(station.stationName);
        updateChannel(CHANNEL_PATH, new StringType(path.toJson()));
        Integer onLine = station.onLine;
        if (onLine != null && onLine == 1) {
            updateStatus(ThingStatus.ONLINE);
            notifySensorHandlers(station.devices, path);
        } else {
            // The sensors follow with BRIDGE_OFFLINE; their inventory data is stale while the
            // station is disconnected, so they must not be set ONLINE again below.
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.station-offline");
        }
    }

    private void updateProperties(Station station, XSensePath path) {
        Map<String, String> properties = new HashMap<>();
        String category = station.category;
        if (category != null) {
            properties.put(Thing.PROPERTY_MODEL_ID, category);
        } else if (getThing().getProperties().containsKey(Thing.PROPERTY_MODEL_ID)) {
            updateProperty(Thing.PROPERTY_MODEL_ID, null);
        }
        properties.put(Thing.PROPERTY_SERIAL_NUMBER, config.stationSn);
        properties.put(Thing.PROPERTY_VENDOR, "X-Sense");
        properties.put(XSenseBindingConstants.PROPERTY_UNIQUE_ID, path.getUniqueId());
        updateProperties(properties);
    }

    private void notifySensorHandlers(@Nullable List<Device> devices, XSensePath path) {
        if (devices == null) {
            // An incomplete response is no proof that the sensors have been removed
            logger.debug("Station {}: the inventory contains no device list, keeping the sensor states",
                    config.stationSn);
            return;
        }
        boolean complete = devices.stream().noneMatch(device -> XSenseDtoUtil.isMissingId(device.deviceSn));
        for (Thing thing : getThing().getThings()) {
            ThingHandler handler = thing.getHandler();
            if (handler instanceof XSenseSensorHandler sensorHandler) {
                Device device = findDevice(devices, sensorHandler.getDeviceSn());
                if (device != null || complete) {
                    sensorHandler.updateFromInventory(device, path);
                }
            }
        }
    }

    private static @Nullable Device findDevice(List<Device> devices, String deviceSn) {
        for (Device device : devices) {
            if (deviceSn.equals(device.deviceSn)) {
                return device;
            }
        }
        return null;
    }

    private void applyChannelLabels(@Nullable String name) {
        List<Channel> channels = labeler.relabel(getThing(), name);
        if (channels != null) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    private void updateChannel(String channelId, State state) {
        if (channelState.update(channelId, state)) {
            updateState(channelId, state);
        }
    }
}
