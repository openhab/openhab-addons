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
package org.openhab.binding.tapocontrol.internal.devices.wifi.hub;

import static org.openhab.binding.tapocontrol.internal.constants.TapoComConstants.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoThingConstants.*;
import static org.openhab.binding.tapocontrol.internal.helpers.utils.TypeUtils.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tapocontrol.internal.devices.dto.ControlChildParam;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildDeviceData;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildList;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildLogListData;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoChildsLogList;
import org.openhab.binding.tapocontrol.internal.devices.dto.TapoTriggerLogParams;
import org.openhab.binding.tapocontrol.internal.devices.wifi.TapoBaseDeviceHandler;
import org.openhab.binding.tapocontrol.internal.discovery.TapoChildDiscoveryService;
import org.openhab.binding.tapocontrol.internal.dto.TapoChildResponse;
import org.openhab.binding.tapocontrol.internal.dto.TapoMultipleRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoResponse;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link TapoHubHandler} is responsible for handling commands, which are
 * sent to the child devices of the hub with a bridge.
 *
 * @author Christian Wild - Initial contribution
 */
@NonNullByDefault
public class TapoHubHandler extends TapoBaseDeviceHandler implements BridgeHandler {
    public static final String CHANNEL_REPRESENTATION_LOGS = "logs";
    public static final String CHANNEL_REPRESENTATION_PROPERTIES = "properties";
    private TapoChildsLogList tapoLogList = new TapoChildsLogList();
    private final Logger logger = LoggerFactory.getLogger(TapoHubHandler.class);
    protected TapoHubData hubData = new TapoHubData();
    private TapoChildList tapoChildsList = new TapoChildList();
    private @NonNullByDefault({}) TapoChildDiscoveryService discoveryService;
    private List<Thing> tapoChildThings = new ArrayList<>();

    public TapoHubHandler(Thing thing) {
        super(thing);
        logger.trace("{} Hub initialized", uid);
    }

    /**
     * Activate Device
     */
    @Override
    protected void activateDevice() {
        super.activateDevice();
        discoveryService.setBackGroundDiscovery(deviceConfig.backgroundDiscovery);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("{} Hub doesn't handle command: {}", uid, command);
    }

    @Override
    public void dispose() {
        logger.trace("{} Hub disposed ", uid);
        super.dispose();
    }

    @Override
    public void childHandlerInitialized(ThingHandler childHandler, Thing childThing) {
        logger.trace("({}) childHandlerInitialized '{}'", uid, childThing.getUID());
        tapoChildThings.add(childThing);
    }

    @Override
    public void childHandlerDisposed(ThingHandler childHandler, Thing childThing) {
        logger.trace("({}) childHandlerDisposed '{}'", uid, childThing.getUID());
        tapoChildThings.remove(childThing);
    }

    /***********************************
     *
     * CHILD DISCOVERY SERVICE
     *
     ************************************/

    /**
     * ACTIVATE DISCOVERY SERVICE
     */

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(TapoChildDiscoveryService.class);
    }

    /**
     * Set DiscoveryService
     *
     * @param discoveryService
     */
    public void setDiscoveryService(TapoChildDiscoveryService discoveryService) {
        discoveryService.setBackGroundDiscovery(deviceConfig.backgroundDiscovery);
        this.discoveryService = discoveryService;
    }

    /****************************
     * PUBLIC FUNCTIONS
     ****************************/

    /**
     * query device Properties
     */
    @Override
    public void queryDeviceData() {
        deviceError.reset();
        if (isLoggedIn(LOGIN_RETRIES)) {
            List<TapoRequest> requests = new ArrayList<>();
            requests.add(new TapoRequest(DEVICE_CMD_GETINFO));
            requests.add(new TapoRequest(DEVICE_CMD_GETCHILDDEVICELIST));
            connector.sendMultipleRequest(requests);
        }
    }

    /**
     * Build request to query Child's trigger logs
     *
     * @param deviceId child's device Id
     */
    private void queryChildTriggerLogs(String deviceId) {
        List<TapoRequest> requests;
        requests = new ArrayList<>();
        TapoTriggerLogParams triggerLogParams = new TapoTriggerLogParams();
        triggerLogParams.setStartId(0);
        triggerLogParams.setPageSize(5);
        requests.add(new TapoRequest(DEVICE_CMD_GET_TRIGGER_LOGS, triggerLogParams));
        TapoMultipleRequest multiRequest = new TapoMultipleRequest(requests);
        ControlChildParam childParams = new ControlChildParam();
        childParams.setDeviceId(deviceId);
        childParams.setChildRequest(multiRequest);
        connector.sendChildLogRequest(new TapoRequest(DEVICE_CMD_CONTROL_CHILD, deviceId, childParams));
    }

    /**
     * Function called by {@link org.openhab.binding.tapocontrol.internal.api.TapoDeviceConnector} if new data were
     * received
     *
     * @param queryCommand command where new data belong to
     */
    @Override
    public void newDataResult(String queryCommand) {
        super.newDataResult(queryCommand);
        switch (queryCommand) {
            case DEVICE_CMD_GETINFO:
                hubData = connector.getResponseData(TapoHubData.class);
                updateChannels(hubData);
                break;
            case DEVICE_CMD_GETCHILDDEVICELIST:
                tapoChildsList = connector.getResponseData(TapoChildList.class);
                updateChildDevices(tapoChildsList);
                queryChildLogs(tapoChildsList);
                break;
            case DEVICE_CMD_GET_TRIGGER_LOGS:
                updateChildTriggerLogs();
                break;
            default:
                responsePasstrough(connector.getResponseData(TapoResponse.class));
                break;
        }
    }

    /****************************
     * CHILD THINGS
     ****************************/

    /****************************
     * Send Command to Child
     */
    public void sendCommandToChild(TapoChildDeviceData childData) {
        connector.sendChildCommand(childData, false);
    }

    /**
     * Queries the Trigger logs of all childs
     *
     * @param childlist list of childs
     */
    public void queryChildLogs(TapoChildList childlist) {
        for (TapoChildDeviceData child : childlist.getChildDeviceList()) {
            if (SUPPORTED_TRIGGER_LOGS.contains(child.getModel())) {
                queryChildTriggerLogs(child.getDeviceId());
            }
        }
    }

    /**
     * Update all Child-Things
     */
    public void updateChildThings() {
        for (Thing thing : tapoChildThings) {
            updateChild(thing, CHANNEL_REPRESENTATION_PROPERTIES);
        }
    }

    /**
     * Update Child single child with special representationProperty
     *
     * @param thingTypeToUpdate ThingTypeUID of Thing to update
     * @param representationProperty Name of representationProperty
     * @param propertyValue Value of representationProperty
     */
    public void updateChild(ThingTypeUID thingTypeToUpdate, String representationProperty, String propertyValue) {
        for (Thing thing : tapoChildThings) {
            ThingTypeUID thingTypeUID = thing.getThingTypeUID();
            if (thingTypeToUpdate.equals(thingTypeUID)) {
                String thingProperty = thing.getProperties().get(representationProperty);
                if (propertyValue.equals(thingProperty)) {
                    updateChild(thing, CHANNEL_REPRESENTATION_PROPERTIES);
                }
            }
        }
    }

    /*
     * Update trigger logs of the child e.g. clicked or rotated for buttons
     *
     */
    private void updateChildTriggerLogs() {
        TapoChildResponse extResponse = connector.getChildLogReponse();
        TapoChildLogListData logList = connector.getObjectFromJson(extResponse.getResponse().result(),
                TapoChildLogListData.class);
        logList.setDeviceId(extResponse.getChildId());
        tapoLogList.AddOrModifyDeviceLogs(logList);
        for (Thing thing : tapoChildThings) {
            String representationProperty = thing.getProperties().get(CHILD_REPRESENTATION_PROPERTY);
            if (representationProperty == null) {
                continue;
            }
            if (representationProperty.equals(extResponse.getChildId())) {
                updateChild(thing, CHANNEL_REPRESENTATION_LOGS);
            }
        }
    }

    /**
     * Update Child-Thing (send refreshCommand)
     *
     * @param thing - Thing to update
     */
    public void updateChild(Thing thing, String kindOfData) {
        ThingHandler handler = thing.getHandler();
        if (handler != null) {
            ChannelUID cUid = new ChannelUID(thing.getUID(), kindOfData);
            handler.handleCommand(cUid, RefreshType.REFRESH);
        }
    }

    /**
     * Set State of all clients
     *
     * @param thingStatus new ThingStatus
     */
    public void updateChildStates(ThingStatus thingStatus) {
        for (Thing thing : tapoChildThings) {
            updateChildState(thing, thingStatus);
        }
    }

    /**
     * Set State of a Thing
     *
     * @param thing Thing to update
     * @param thingStatus new ThingStatus
     */
    public void updateChildState(Thing thing, ThingStatus thingStatus) {
        logger.trace("{} set child states to {} by hub", uid, thingStatus);
        ThingHandler handler = thing.getHandler();
        if (handler != null) {
            if (ThingStatus.OFFLINE.equals(thingStatus)) {
                handler.bridgeStatusChanged(new ThingStatusInfo(thingStatus, ThingStatusDetail.BRIDGE_OFFLINE, ""));
            } else {
                handler.bridgeStatusChanged(new ThingStatusInfo(thingStatus, ThingStatusDetail.NONE, ""));
            }
        }
    }

    /****************************
     * UPDATE HUB CHANNELS
     ****************************/

    /**
     * Update Channels
     */
    protected void updateChannels(TapoHubData hubData) {
        updateState(getChannelID(CHANNEL_GROUP_ALARM, CHANNEL_ALARM_ACTIVE), getOnOffType(hubData.alarmIsActive()));
        updateState(getChannelID(CHANNEL_GROUP_ALARM, CHANNEL_ALARM_SOURCE), getStringType(hubData.getAlarmSource()));
        updateState(getChannelID(CHANNEL_GROUP_DEVICE, CHANNEL_WIFI_STRENGTH),
                getDecimalType(hubData.getSignalLevel()));
        updateState(getChannelID(CHANNEL_GROUP_DEVICE, CHANNEL_OVERHEAT), getOnOffType(hubData.isOverheated()));
    }

    /**
     * Update channels of child devices
     */
    protected void updateChildDevices(TapoChildList childList) {
        tapoChildsList = childList;
        if (discoveryService.isBackgroundDiscoveryEnabled()) {
            discoveryService.thingsDiscovered(childList.getChildDeviceList());
        }
        /* update children */
        updateChildThings();
    }

    /****************************
     * HUB GETTERS
     ****************************/

    public ThingUID getUID() {
        return getThing().getUID();
    }

    public List<TapoChildDeviceData> getChildDevices() {
        return tapoChildsList.getChildDeviceList();
    }

    /*
     * get child data of a decicated device
     *
     * @param deviceId child reference (serial Number)
     */
    public TapoChildDeviceData getChild(String deviceSerial) {
        List<TapoChildDeviceData> childDeviceList = tapoChildsList.getChildDeviceList();
        for (int i = 0; i < childDeviceList.size(); i++) {
            TapoChildDeviceData child = childDeviceList.get(i);
            if (child.getDeviceId().equals(deviceSerial)) {
                return child;
            }
        }
        logger.debug("child not found in deviceList '{}'", deviceSerial);
        return new TapoChildDeviceData();
    }

    /*
     * get trigger logs of a decicated device
     *
     * @param deviceId child reference (serial Number)
     */
    @Nullable
    public TapoChildLogListData getChildTriggerLogs(String deviceId) {
        TapoChildLogListData logList = tapoLogList.getResult(deviceId);
        if (logList == null) {
            return null;
        }
        return logList;
    }

}
