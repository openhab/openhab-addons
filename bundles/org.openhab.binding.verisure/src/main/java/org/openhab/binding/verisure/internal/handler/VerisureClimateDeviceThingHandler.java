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
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO.Gui;
import org.openhab.binding.verisure.internal.dto.VerisureBatteryStatusDTO;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO.Climate;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO.Threshold;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Handler for all Climate Device thing types that Verisure provides (smoke detector, water detector,
 * siren, and night control).
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Fixed switch fallthrough, trigger routing, and Thing properties
 */
@NonNullByDefault
public class VerisureClimateDeviceThingHandler extends VerisureThingHandler<VerisureClimatesDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_SMOKEDETECTOR,
            THING_TYPE_WATERDETECTOR, THING_TYPE_SIREN, THING_TYPE_NIGHT_CONTROL);

    public VerisureClimateDeviceThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            super.handleCommand(channelUID, command);
            return;
        }
        switch (channelUID.getId()) {
            case CHANNEL_TEMPERATURE_ALERT_MIN:
            case CHANNEL_TEMPERATURE_ALERT_MIN_ENABLED:
                handleThreshold(Threshold.SENSOR_TYPE_TEMPERATURE, true, command);
                break;
            case CHANNEL_TEMPERATURE_ALERT_MAX:
            case CHANNEL_TEMPERATURE_ALERT_MAX_ENABLED:
                handleThreshold(Threshold.SENSOR_TYPE_TEMPERATURE, false, command);
                break;
            case CHANNEL_HUMIDITY_ALERT_MIN:
            case CHANNEL_HUMIDITY_ALERT_MIN_ENABLED:
                handleThreshold(Threshold.SENSOR_TYPE_HUMIDITY, true, command);
                break;
            case CHANNEL_HUMIDITY_ALERT_MAX:
            case CHANNEL_HUMIDITY_ALERT_MAX_ENABLED:
                handleThreshold(Threshold.SENSOR_TYPE_HUMIDITY, false, command);
                break;
            default:
                super.handleCommand(channelUID, command);
        }
    }

    private void handleThreshold(String sensorType, boolean isMin, Command command) {
        VerisureSession session = getSession();
        VerisureClimatesDTO climateJSON = session != null
                ? session.getVerisureThing(config.getDeviceId(), getVerisureThingClass())
                : null;
        List<Climate> climateList = climateJSON != null ? climateJSON.getData().getInstallation().getClimates() : null;
        if (climateJSON == null || climateList == null || climateList.isEmpty()) {
            return;
        }
        Climate climate = climateList.get(0);
        changeAlertLimit(climate.getThresholds(), climate.getDevice().getDeviceLabel(), climateJSON.getSiteId(),
                sensorType, isMin, command);
    }

    @Override
    public Class<VerisureClimatesDTO> getVerisureThingClass() {
        return VerisureClimatesDTO.class;
    }

    @Override
    public synchronized void update(VerisureClimatesDTO thing) {
        updateClimateDeviceState(thing);
        updateClimateProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateClimateProperties(VerisureClimatesDTO dto) {
        Map<String, String> extra = new HashMap<>();
        List<Climate> climateList = dto.getData().getInstallation().getClimates();
        if (climateList != null && !climateList.isEmpty()) {
            Gui gui = climateList.get(0).getDevice().getGui();
            String modelLabel = gui != null ? gui.getLabel() : null;
            if (modelLabel != null && !modelLabel.isBlank()) {
                extra.put(Thing.PROPERTY_MODEL_ID, modelLabel);
            }
        }
        updateCommonProperties(dto, extra);
    }

    private void updateClimateDeviceState(VerisureClimatesDTO climateJSON) {
        getThing().getChannels().stream().map(Channel::getUID)
                .filter(channelUID -> isLinked(channelUID) && !CHANNEL_TIMESTAMP.equals(channelUID.getId())
                        && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                        && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                .forEach(channelUID -> {
                    State state = getValue(channelUID.getId(), climateJSON);
                    updateState(channelUID, state);
                });
        List<Climate> climateList = climateJSON.getData().getInstallation().getClimates();
        if (climateList != null && !climateList.isEmpty()) {
            String timeStamp = climateList.get(0).getTemperatureTimestamp();
            if (timeStamp != null) {
                updateTimeStamp(timeStamp);
            }
        }
        updateInstallationChannels(climateJSON);
    }

    public State getValue(String channelId, VerisureClimatesDTO climateJSON) {
        List<Climate> climateList = climateJSON.getData().getInstallation().getClimates();
        switch (channelId) {
            case CHANNEL_TEMPERATURE:
                if (climateList != null && !climateList.isEmpty()) {
                    return new QuantityType<>(climateList.get(0).getTemperatureValue(), SIUnits.CELSIUS);
                }
                return UnDefType.UNDEF;
            case CHANNEL_HUMIDITY:
                if (climateList != null && !climateList.isEmpty() && climateList.get(0).isHumidityEnabled()) {
                    return new QuantityType<>(climateList.get(0).getHumidityValue(), Units.PERCENT);
                }
                return UnDefType.UNDEF;
            case CHANNEL_HUMIDITY_ENABLED:
                if (climateList != null && !climateList.isEmpty()) {
                    return OnOffType.from(climateList.get(0).isHumidityEnabled());
                }
                return UnDefType.UNDEF;
            case CHANNEL_LOCATION:
                String location = climateJSON.getLocation();
                return location != null ? new StringType(location) : UnDefType.NULL;
            case CHANNEL_BATTERY_STATUS:
                return OnOffType.from(VerisureBatteryStatusDTO.isLowBattery(climateJSON.getBatteryStatus()));
            case CHANNEL_BATTERY_LEVEL:
                Integer batteryLevel = climateJSON.getBatteryLevel();
                return batteryLevel != null ? new DecimalType(batteryLevel) : UnDefType.UNDEF;
            case CHANNEL_TEMPERATURE_ALERT_MIN:
                return getAlertLimit(getThresholds(climateList), Threshold.SENSOR_TYPE_TEMPERATURE, true);
            case CHANNEL_TEMPERATURE_ALERT_MAX:
                return getAlertLimit(getThresholds(climateList), Threshold.SENSOR_TYPE_TEMPERATURE, false);
            case CHANNEL_HUMIDITY_ALERT_MIN:
                return getAlertLimit(getThresholds(climateList), Threshold.SENSOR_TYPE_HUMIDITY, true);
            case CHANNEL_HUMIDITY_ALERT_MAX:
                return getAlertLimit(getThresholds(climateList), Threshold.SENSOR_TYPE_HUMIDITY, false);
            case CHANNEL_TEMPERATURE_ALERT_MIN_ENABLED:
                return getAlertLimitEnabled(getThresholds(climateList), Threshold.SENSOR_TYPE_TEMPERATURE, true);
            case CHANNEL_TEMPERATURE_ALERT_MAX_ENABLED:
                return getAlertLimitEnabled(getThresholds(climateList), Threshold.SENSOR_TYPE_TEMPERATURE, false);
            case CHANNEL_HUMIDITY_ALERT_MIN_ENABLED:
                return getAlertLimitEnabled(getThresholds(climateList), Threshold.SENSOR_TYPE_HUMIDITY, true);
            case CHANNEL_HUMIDITY_ALERT_MAX_ENABLED:
                return getAlertLimitEnabled(getThresholds(climateList), Threshold.SENSOR_TYPE_HUMIDITY, false);
        }
        return UnDefType.UNDEF;
    }

    private List<Threshold> getThresholds(@Nullable List<Climate> climateList) {
        return climateList != null && !climateList.isEmpty() ? climateList.get(0).getThresholds() : List.of();
    }

    @Override
    public void updateTriggerChannel(String event) {
        ThingTypeUID type = getThing().getThingTypeUID();
        String triggerChannelId = resolveTriggerChannelId(type);
        logger.debug("ClimateThingHandler ({}) trigger event {} on channel {}", type, event, triggerChannelId);
        triggerChannel(triggerChannelId, event);
    }

    static String resolveTriggerChannelId(ThingTypeUID thingTypeUID) {
        if (THING_TYPE_WATERDETECTOR.equals(thingTypeUID)) {
            return CHANNEL_WATER_DETECTION_TRIGGER_CHANNEL;
        }
        if (THING_TYPE_SIREN.equals(thingTypeUID)) {
            return CHANNEL_SIREN_TRIGGER_CHANNEL;
        }
        if (THING_TYPE_NIGHT_CONTROL.equals(thingTypeUID)) {
            return CHANNEL_NIGHT_CONTROL_TRIGGER_CHANNEL;
        }
        return CHANNEL_SMOKE_DETECTION_TRIGGER_CHANNEL;
    }
}
