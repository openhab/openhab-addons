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
package org.openhab.binding.boschshc.internal.devices.camera;

import static org.openhab.binding.boschshc.internal.devices.BoschSHCBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.boschshc.internal.exceptions.BoschSHCException;
import org.openhab.binding.boschshc.internal.services.cameraambientlight.CameraAmbientLightService;
import org.openhab.binding.boschshc.internal.services.cameraambientlight.dto.CameraAmbientLightServiceState;
import org.openhab.binding.boschshc.internal.services.camerafrontlight.CameraFrontLightService;
import org.openhab.binding.boschshc.internal.services.camerafrontlight.dto.CameraFrontLightServiceState;
import org.openhab.binding.boschshc.internal.services.dto.OnOffState;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;

/**
 * Handler for the Eyes outdoor camera II.
 * 
 * @author David Pace - Initial contribution
 *
 */
@NonNullByDefault
public class OutdoorCamera2Handler extends CameraHandler {

    private final CameraAmbientLightService ambientLightService;
    private final CameraFrontLightService frontLightService;

    public OutdoorCamera2Handler(Thing thing) {
        super(thing);

        this.ambientLightService = new CameraAmbientLightService();
        this.frontLightService = new CameraFrontLightService();
    }

    @Override
    protected void initializeServices() throws BoschSHCException {
        super.initializeServices();

        this.registerService(this.ambientLightService, this::updateChannels, List.of(CHANNEL_AMBIENT_LIGHT));
        this.registerService(this.frontLightService, this::updateChannels, List.of(CHANNEL_FRONT_LIGHT));
    }

    private void updateChannels(CameraAmbientLightServiceState state) {
        updateState(CHANNEL_AMBIENT_LIGHT, state.value.toOnOffCommand());
    }

    private void updateChannels(CameraFrontLightServiceState state) {
        updateState(CHANNEL_FRONT_LIGHT, state.value.toOnOffCommand());
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        super.handleCommand(channelUID, command);

        if (channelUID.getId().equals(CHANNEL_AMBIENT_LIGHT) && command instanceof OnOffType onOffCommand) {
            CameraAmbientLightServiceState newState = new CameraAmbientLightServiceState();
            newState.value = OnOffState.fromOnOffCommand(onOffCommand);
            this.updateServiceState(this.ambientLightService, newState);
        } else if (channelUID.getId().equals(CHANNEL_FRONT_LIGHT) && command instanceof OnOffType onOffCommand) {
            CameraFrontLightServiceState newState = new CameraFrontLightServiceState();
            newState.value = OnOffState.fromOnOffCommand(onOffCommand);
            this.updateServiceState(this.frontLightService, newState);
        }
    }
}
