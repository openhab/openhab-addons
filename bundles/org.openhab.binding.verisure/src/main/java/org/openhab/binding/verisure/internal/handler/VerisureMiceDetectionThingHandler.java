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
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO.Threshold;
import org.openhab.binding.verisure.internal.dto.VerisureMiceDetectionDTO;
import org.openhab.binding.verisure.internal.dto.VerisureMiceDetectionDTO.Detection;
import org.openhab.binding.verisure.internal.dto.VerisureMiceDetectionDTO.Mouse;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.core.library.types.DecimalType;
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
 * Handler for the Mice Detection thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Thing properties support
 */
@NonNullByDefault
public class VerisureMiceDetectionThingHandler extends VerisureThingHandler<VerisureMiceDetectionDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_MICE_DETECTION);

    public VerisureMiceDetectionThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Class<VerisureMiceDetectionDTO> getVerisureThingClass() {
        return VerisureMiceDetectionDTO.class;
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
                handleThreshold(true, command);
                break;
            case CHANNEL_TEMPERATURE_ALERT_MAX:
            case CHANNEL_TEMPERATURE_ALERT_MAX_ENABLED:
                handleThreshold(false, command);
                break;
            default:
                super.handleCommand(channelUID, command);
        }
    }

    private void handleThreshold(boolean isMin, Command command) {
        VerisureSession session = getSession();
        VerisureMiceDetectionDTO miceDetectionJSON = session != null
                ? session.getVerisureThing(config.getDeviceId(), getVerisureThingClass())
                : null;
        List<Mouse> miceList = miceDetectionJSON != null ? miceDetectionJSON.getData().getInstallation().getMice()
                : null;
        if (miceDetectionJSON == null || miceList == null || miceList.isEmpty()) {
            return;
        }
        changeAlertLimit(miceDetectionJSON.getThresholds(), miceList.get(0).getDevice().getDeviceLabel(),
                miceDetectionJSON.getSiteId(), Threshold.SENSOR_TYPE_TEMPERATURE, isMin, command);
    }

    @Override
    public synchronized void update(VerisureMiceDetectionDTO thing) {
        updateMiceDetectionState(thing);
        updateMiceProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateMiceProperties(VerisureMiceDetectionDTO dto) {
        Map<String, String> extra = new HashMap<>();
        List<Mouse> list = dto.getData().getInstallation().getMice();
        if (list != null && !list.isEmpty()) {
            Object type = list.get(0).getType();
            if (type != null && !type.toString().isBlank()) {
                extra.put(PROPERTY_SENSOR_TYPE, type.toString());
            }
        }
        updateCommonProperties(dto, extra);
    }

    private void updateMiceDetectionState(VerisureMiceDetectionDTO miceDetectionJSON) {
        List<Mouse> miceList = miceDetectionJSON.getData().getInstallation().getMice();
        if (miceList != null && !miceList.isEmpty()) {
            Mouse mouse = miceList.get(0);
            getThing().getChannels().stream().map(Channel::getUID)
                    .filter(channelUID -> isLinked(channelUID) && !CHANNEL_TIMESTAMP.equals(channelUID.getId())
                            && !CHANNEL_TEMPERATURE_TIMESTAMP.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_ID.equals(channelUID.getId())
                            && !CHANNEL_INSTALLATION_NAME.equals(channelUID.getId()))
                    .forEach(channelUID -> {
                        State state = getValue(channelUID.getId(), miceDetectionJSON, mouse);
                        updateState(channelUID, state);
                    });
            if (!mouse.getDetections().isEmpty()) {
                updateTimeStamp(mouse.getDetections().get(0).getNodeTime());
            }
            updateTimeStamp(miceDetectionJSON.getTemperatureTime(), CHANNEL_TEMPERATURE_TIMESTAMP);
            updateInstallationChannels(miceDetectionJSON);
        } else {
            logger.debug("MiceList is empty!");
        }
    }

    public State getValue(String channelId, VerisureMiceDetectionDTO miceDetectionJSON, Mouse mouse) {
        switch (channelId) {
            case CHANNEL_COUNT_LATEST_DETECTION:
                if (mouse.getDetections().isEmpty()) {
                    return new DecimalType(0);
                } else {
                    return new DecimalType(mouse.getDetections().get(0).getCount());
                }
            case CHANNEL_COUNT_LAST_24_HOURS:
                if (mouse.getDetections().isEmpty()) {
                    return new DecimalType(0);
                } else {
                    return new DecimalType(mouse.getDetections().stream().mapToInt(Detection::getCount).sum());
                }
            case CHANNEL_DURATION_LATEST_DETECTION:
                if (mouse.getDetections().isEmpty()) {
                    return new QuantityType<>(0, Units.SECOND);
                } else {
                    return new QuantityType<>(mouse.getDetections().get(0).getDuration(), Units.SECOND);
                }
            case CHANNEL_DURATION_LAST_24_HOURS:
                if (mouse.getDetections().isEmpty()) {
                    return new QuantityType<>(0, Units.SECOND);
                } else {
                    return new QuantityType<>(mouse.getDetections().stream().mapToInt(Detection::getDuration).sum(),
                            Units.SECOND);
                }
            case CHANNEL_LOCATION:
                String location = mouse.getDevice().getArea();
                return location != null ? new StringType(location) : UnDefType.NULL;
            case CHANNEL_TEMPERATURE:
                double temperature = miceDetectionJSON.getTemperatureValue();
                return temperature != VerisureMiceDetectionDTO.UNDEFINED
                        ? new QuantityType<>(temperature, SIUnits.CELSIUS)
                        : UnDefType.UNDEF;
            case CHANNEL_TEMPERATURE_ALERT_MIN:
                return getAlertLimit(miceDetectionJSON.getThresholds(), Threshold.SENSOR_TYPE_TEMPERATURE, true);
            case CHANNEL_TEMPERATURE_ALERT_MAX:
                return getAlertLimit(miceDetectionJSON.getThresholds(), Threshold.SENSOR_TYPE_TEMPERATURE, false);
            case CHANNEL_TEMPERATURE_ALERT_MIN_ENABLED:
                return getAlertLimitEnabled(miceDetectionJSON.getThresholds(), Threshold.SENSOR_TYPE_TEMPERATURE, true);
            case CHANNEL_TEMPERATURE_ALERT_MAX_ENABLED:
                return getAlertLimitEnabled(miceDetectionJSON.getThresholds(), Threshold.SENSOR_TYPE_TEMPERATURE,
                        false);
        }
        return UnDefType.UNDEF;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("MiceThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_MICE_DETECTION_TRIGGER_CHANNEL, event);
    }
}
