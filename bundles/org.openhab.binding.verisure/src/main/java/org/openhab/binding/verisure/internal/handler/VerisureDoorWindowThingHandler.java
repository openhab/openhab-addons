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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureDoorWindowsDTO;
import org.openhab.binding.verisure.internal.dto.VerisureDoorWindowsDTO.DoorWindow;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Handler for the Door/Window Sensor thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Thing properties and area fallback support
 */
@NonNullByDefault
public class VerisureDoorWindowThingHandler extends VerisureThingHandler<VerisureDoorWindowsDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_DOORWINDOW);

    public VerisureDoorWindowThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Class<VerisureDoorWindowsDTO> getVerisureThingClass() {
        return VerisureDoorWindowsDTO.class;
    }

    @Override
    public synchronized void update(VerisureDoorWindowsDTO thing) {
        updateDoorWindowState(thing);
        updateDoorWindowProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateDoorWindowProperties(VerisureDoorWindowsDTO dto) {
        Map<String, String> extra = new HashMap<>();
        List<DoorWindow> list = dto.getData().getInstallation().getDoorWindows();
        if (list != null && !list.isEmpty()) {
            DoorWindow dw = list.get(0);
            extra.put(PROPERTY_WIRED, Boolean.toString(dw.getWired()));
            String type = dw.getType();
            if (type != null && !type.isBlank()) {
                extra.put(PROPERTY_SENSOR_TYPE, type);
            }
        }
        updateCommonProperties(dto, extra);
    }

    private void updateDoorWindowState(VerisureDoorWindowsDTO doorWindowJSON) {
        List<DoorWindow> doorWindowList = doorWindowJSON.getData().getInstallation().getDoorWindows();
        if (doorWindowList != null && !doorWindowList.isEmpty()) {
            DoorWindow doorWindow = doorWindowList.get(0);
            getThing().getChannels().stream().map(Channel::getUID)
                    .filter(channelUID -> isLinked(channelUID) && !CHANNEL_TIMESTAMP.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                    .forEach(channelUID -> {
                        State state = getValue(channelUID.getId(), doorWindow, doorWindowJSON);
                        updateState(channelUID, state);
                    });
            updateTimeStamp(doorWindow.getReportTime());
            updateInstallationChannels(doorWindowJSON);
        } else {
            logger.debug("DoorWindow list is empty!");
        }
    }

    public State getValue(String channelId, DoorWindow doorWindow, VerisureDoorWindowsDTO doorWindowJSON) {
        switch (channelId) {
            case CHANNEL_STATE:
                return "OPEN".equals(doorWindow.getState()) ? OpenClosedType.OPEN : OpenClosedType.CLOSED;
            case CHANNEL_LOCATION:
                String location = doorWindow.getArea();
                return location != null ? new StringType(location) : UnDefType.UNDEF;
            case CHANNEL_BATTERY_STATUS:
                return OnOffType.from(VerisureBatteryStatusDTO.isLowBattery(doorWindowJSON.getBatteryStatus()));
            case CHANNEL_BATTERY_LEVEL:
                Integer batteryLevel = doorWindowJSON.getBatteryLevel();
                return batteryLevel != null ? new DecimalType(batteryLevel) : UnDefType.UNDEF;
        }
        return UnDefType.UNDEF;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("DoorWindowThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_DOOR_WINDOW_TRIGGER_CHANNEL, event);
    }
}
