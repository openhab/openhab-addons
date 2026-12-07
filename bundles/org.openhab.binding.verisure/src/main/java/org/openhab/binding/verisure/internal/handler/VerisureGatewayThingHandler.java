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
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO;
import org.openhab.binding.verisure.internal.dto.VerisureGatewayDTO.CommunicationState;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Handler for the Gateway thing type that Verisure provides.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Fixed carrier/media channel matching and Thing properties
 */
@NonNullByDefault
public class VerisureGatewayThingHandler extends VerisureThingHandler<VerisureGatewayDTO> {

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_GATEWAY);

    public VerisureGatewayThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public Class<VerisureGatewayDTO> getVerisureThingClass() {
        return VerisureGatewayDTO.class;
    }

    @Override
    public synchronized void update(VerisureGatewayDTO thing) {
        updateGatewayState(thing);
        updateGatewayProperties(thing);
        updateStatus(ThingStatus.ONLINE);
    }

    private void updateGatewayProperties(VerisureGatewayDTO gatewayJSON) {
        Map<String, String> extra = new HashMap<>();
        String firmwareVersion = gatewayJSON.getFirmwareVersion();
        if (firmwareVersion != null && !firmwareVersion.isBlank()) {
            extra.put(Thing.PROPERTY_FIRMWARE_VERSION, firmwareVersion);
        }
        String latestFirmwareVersion = gatewayJSON.getLatestFirmwareVersion();
        if (latestFirmwareVersion != null && !latestFirmwareVersion.isBlank()) {
            extra.put(PROPERTY_LATEST_FIRMWARE_VERSION, latestFirmwareVersion);
        }
        List<CommunicationState> list = gatewayJSON.getData().getInstallation().getCommunicationState();
        if (list != null && !list.isEmpty()) {
            Gui gui = list.get(0).getDevice().getGui();
            String modelLabel = gui != null ? gui.getLabel() : null;
            if (modelLabel != null && !modelLabel.isBlank()) {
                extra.put(Thing.PROPERTY_MODEL_ID, modelLabel);
            }
        }
        updateCommonProperties(gatewayJSON, extra);
    }

    private void updateGatewayState(VerisureGatewayDTO gatewayJSON) {
        List<CommunicationState> communicationStateList = gatewayJSON.getData().getInstallation()
                .getCommunicationState();
        if (communicationStateList == null || communicationStateList.isEmpty()) {
            logger.debug("Empty communication state list.");
            return;
        }
        CommunicationState primary = communicationStateList.get(0);
        getThing().getChannels().stream().map(Channel::getUID).filter(this::isLinked).forEach(channelUID -> {
            String channelId = channelUID.getId();
            switch (channelId) {
                case CHANNEL_STATUS_GSM_OVER_UDP ->
                    updateCarrierStatus(channelUID.getId(), findCarrier(communicationStateList, "GSM", "UDP"));
                case CHANNEL_STATUS_GSM_OVER_SMS ->
                    updateCarrierStatus(channelUID.getId(), findCarrier(communicationStateList, "GSM", "SMS"));
                case CHANNEL_STATUS_GPRS_OVER_UDP ->
                    updateCarrierStatus(channelUID.getId(), findCarrier(communicationStateList, "GPRS", "UDP"));
                case CHANNEL_STATUS_ETH_OVER_UDP ->
                    updateCarrierStatus(channelUID.getId(), findCarrier(communicationStateList, "ETH", "UDP"));
                case CHANNEL_TEST_TIME_GSM_OVER_UDP ->
                    updateCarrierTestTime(channelUID, findCarrier(communicationStateList, "GSM", "UDP"));
                case CHANNEL_TEST_TIME_GSM_OVER_SMS ->
                    updateCarrierTestTime(channelUID, findCarrier(communicationStateList, "GSM", "SMS"));
                case CHANNEL_TEST_TIME_GPRS_OVER_UDP ->
                    updateCarrierTestTime(channelUID, findCarrier(communicationStateList, "GPRS", "UDP"));
                case CHANNEL_TEST_TIME_ETH_OVER_UDP ->
                    updateCarrierTestTime(channelUID, findCarrier(communicationStateList, "ETH", "UDP"));
                case CHANNEL_GATEWAY_MODEL -> {
                    Gui gui = primary.getDevice().getGui();
                    String model = gui != null ? gui.getLabel() : null;
                    updateState(channelUID, model != null ? new StringType(model) : UnDefType.NULL);
                }
                case CHANNEL_LOCATION -> {
                    String location = primary.getDevice().getArea();
                    updateState(channelUID, location != null ? new StringType(location) : UnDefType.NULL);
                }
                default -> {
                    // Handled by updateInstallationChannels or trigger channel
                }
            }
        });
        updateInstallationChannels(gatewayJSON);
    }

    private void updateCarrierStatus(String channelId, @Nullable CommunicationState state) {
        if (state == null) {
            return;
        }
        String result = state.getResult();
        State ohState = result != null ? new StringType(result) : UnDefType.NULL;
        updateState(channelId, ohState);
    }

    private void updateCarrierTestTime(org.openhab.core.thing.ChannelUID channelUID,
            @Nullable CommunicationState state) {
        if (state != null && state.getTestDate() != null) {
            updateTimeStamp(state.getTestDate(), channelUID);
        }
    }

    static @Nullable CommunicationState findCarrier(List<CommunicationState> states, String carrierType,
            String mediaType) {
        for (CommunicationState state : states) {
            if (carrierType.equalsIgnoreCase(state.getHardwareCarrierType())
                    && mediaType.equalsIgnoreCase(state.getMediaType())) {
                return state;
            }
        }
        return null;
    }

    @Override
    public void updateTriggerChannel(String event) {
        logger.debug("GatewayThingHandler trigger event {}", event);
        triggerChannel(CHANNEL_GATEWAY_TRIGGER_CHANNEL, event);
    }
}
