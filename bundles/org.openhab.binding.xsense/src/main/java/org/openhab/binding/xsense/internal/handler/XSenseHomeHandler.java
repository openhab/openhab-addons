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

import static org.openhab.binding.xsense.internal.XSenseBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.House;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.Station;
import org.openhab.binding.xsense.internal.api.dto.XSenseApiDto.StationList;
import org.openhab.binding.xsense.internal.config.XSenseHomeConfiguration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link XSenseHomeHandler} represents a home (house) of the X-Sense account. It receives the
 * house state from the account handler's inventory polls and propagates the station list to its
 * base station child handlers.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseHomeHandler extends XSenseBridgeHandler {

    private final Logger logger = LoggerFactory.getLogger(XSenseHomeHandler.class);

    // Written in initialize(), read via getHouseId() from the account handler's poll thread
    private volatile XSenseHomeConfiguration config = new XSenseHomeConfiguration();

    public XSenseHomeHandler(Bridge bridge) {
        super(bridge);
    }

    @Override
    protected @Nullable String readConfiguration() {
        config = getConfigAs(XSenseHomeConfiguration.class);
        return config.houseId.isBlank() ? "@text/offline.config-error-house-id" : null;
    }

    public String getHouseId() {
        return config.houseId;
    }

    /**
     * Requests an inventory refresh from the account handler.
     */
    @Override
    public void requestRefresh() {
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof XSenseAccountHandler accountHandler) {
            accountHandler.requestRefresh();
        }
    }

    /**
     * Applies the current inventory data to this thing: status, properties, path channel and
     * propagation to child station handlers. This is the single state-application entry point for
     * the home level, called by the account handler after each inventory poll.
     *
     * @param house the house data, or null when the house is no longer part of the account
     * @param stationList the stations of the house, or null when unavailable
     * @param accountId the id of the owning account (thing UID id, not the email), used to build
     *            the path channel
     */
    public void updateFromInventory(@Nullable House house, @Nullable StationList stationList, String accountId) {
        if (house == null) {
            updateStatus(ThingStatusDetail.GONE, "@text/offline.home-not-found");
            return;
        }
        XSensePath path = XSensePath.account(accountId).withHome(config.houseId, house.houseName);
        updateProperties(house, path);
        applyChannelLabels(house.houseName);
        updateStatus(ThingStatus.ONLINE);
        updateChannel(CHANNEL_PATH, new StringType(path.toJson()));
        notifyStationHandlers(stationList, path);
    }

    private void updateProperties(House house, XSensePath path) {
        Map<String, String> properties = new HashMap<>();
        String houseName = house.houseName;
        if (houseName != null) {
            properties.put(PROPERTY_HOUSE_NAME, houseName);
        } else if (getThing().getProperties().containsKey(PROPERTY_HOUSE_NAME)) {
            updateProperty(PROPERTY_HOUSE_NAME, null);
        }
        properties.put(PROPERTY_HOUSE_ID, config.houseId);
        properties.put(PROPERTY_UNIQUE_ID, path.getUniqueId());
        updateProperties(properties);
    }

    private void notifyStationHandlers(@Nullable StationList stationList, XSensePath path) {
        List<Station> stations = stationList != null ? stationList.stations : null;
        if (stations == null) {
            // An incomplete response is no proof that the stations have been removed
            logger.debug("Home {}: the inventory contains no station list, keeping the station states", config.houseId);
            return;
        }
        updateChildren(getThing().getThings(), XSenseStationHandler.class, stations, station -> station.stationSn,
                XSenseStationHandler::getStationSn, (handler, station) -> handler.updateFromInventory(station, path));
    }
}
