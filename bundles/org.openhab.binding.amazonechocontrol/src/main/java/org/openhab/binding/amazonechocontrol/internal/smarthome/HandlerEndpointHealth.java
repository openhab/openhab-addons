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
package org.openhab.binding.amazonechocontrol.internal.smarthome;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.amazonechocontrol.internal.connection.Connection;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.handler.SmartHomeDeviceHandler;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * The {@link HandlerEndpointHealth} is responsible for the Alexa.EndpointHealth interface
 *
 * @author Jan N. Klug - Initial contribution
 */
@NonNullByDefault
public class HandlerEndpointHealth extends AbstractInterfaceHandler {
    public static final String INTERFACE = "Alexa.EndpointHealth";

    private static final ChannelInfo LOW_BATTERY_STATE = new ChannelInfo("batteryState", "lowBattery",
            DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_LOW_BATTERY);
    private static final ChannelInfo BATTERY_LEVEL_STATE = new ChannelInfo("batteryState", "batteryLevel",
            DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_BATTERY_LEVEL);
    private static final ChannelInfo CONNECTIVITY_STATE = new ChannelInfo("connectivity", "connectivity",
            Constants.CHANNEL_TYPE_CONNECTIVITY);

    private final Logger logger = LoggerFactory.getLogger(HandlerEndpointHealth.class);
    private String lastUnknownState = "";

    public HandlerEndpointHealth(SmartHomeDeviceHandler smartHomeDeviceHandler) {
        super(smartHomeDeviceHandler, List.of(INTERFACE));
    }

    @Override
    protected Set<ChannelInfo> findChannelInfos(JsonSmartHomeCapability capability, @Nullable String property) {
        if (LOW_BATTERY_STATE.propertyName.equals(property)) {
            return Set.of(LOW_BATTERY_STATE, BATTERY_LEVEL_STATE);
        } else if (CONNECTIVITY_STATE.propertyName.equals(property)) {
            return Set.of(CONNECTIVITY_STATE);
        }
        return Set.of();
    }

    @Override
    public void updateChannels(String interfaceName, List<JsonObject> stateList, UpdateChannelResult result) {
        for (JsonObject state : stateList) {
            String stateName = state.get("name").getAsString();
            if (LOW_BATTERY_STATE.propertyName.equals(stateName)) {
                if (state.get("value") instanceof JsonObject batteryHealthObject) {
                    State lowBattery = UnDefType.UNDEF;
                    State batteryLevel = UnDefType.UNDEF;
                    // first try if we have health
                    if (batteryHealthObject.get("health") instanceof JsonObject healthObject
                            && healthObject.get("state") instanceof JsonPrimitive reportedState) {
                        String status = reportedState.getAsString();
                        lowBattery = switch (status) {
                            case "OK" -> OnOffType.OFF;
                            case "WARNING", "CRITICAL" -> OnOffType.ON;
                            case "UNKNOWN" -> UnDefType.UNDEF;
                            default -> {
                                if (!status.equals(lastUnknownState)) {
                                    lastUnknownState = status;
                                    logger.warn("Ignoring unknown battery state {} of device {}", status,
                                            smartHomeDeviceHandler.getId());
                                }
                                yield UnDefType.UNDEF;
                            }
                        };
                    }
                    // try if we know the percentage
                    if (batteryHealthObject.get("levelPercentage") instanceof JsonPrimitive levelPercentage) {
                        batteryLevel = new QuantityType<>(levelPercentage.getAsDouble(), Units.PERCENT);
                        if (UnDefType.UNDEF.equals(lowBattery)) {
                            lowBattery = OnOffType.from(levelPercentage.getAsInt() < 10);
                        }
                    }
                    updateState(LOW_BATTERY_STATE.channelId, lowBattery);
                    updateState(BATTERY_LEVEL_STATE.channelId, batteryLevel);
                }
            } else if (CONNECTIVITY_STATE.propertyName.equals(stateName)) {
                JsonObject connectivityValueObject = state.get("value").getAsJsonObject();
                if (connectivityValueObject != null) {
                    String connectivityValue = connectivityValueObject.get("value").getAsString();
                    if ("OK".equals(connectivityValue)) {
                        updateState(CONNECTIVITY_STATE.channelId, new StringType(connectivityValue));
                    } else if (connectivityValue != null) {
                        String connectivityReason = "UNKNOWN";
                        if (connectivityValueObject.has("reason")) {
                            connectivityReason = connectivityValueObject.get("reason").getAsString();
                        }
                        updateState(CONNECTIVITY_STATE.channelId,
                                new StringType(connectivityValue + " / " + connectivityReason));
                    } else {
                        updateState(CONNECTIVITY_STATE.channelId, UnDefType.UNDEF);
                    }
                }
            }
        }
    }

    @Override
    public boolean handleCommand(Connection connection, JsonSmartHomeDevice shd, String entityId,
            List<JsonSmartHomeCapability> capabilities, String channelId, Command command)
            throws IOException, InterruptedException {
        return false;
    }
}
