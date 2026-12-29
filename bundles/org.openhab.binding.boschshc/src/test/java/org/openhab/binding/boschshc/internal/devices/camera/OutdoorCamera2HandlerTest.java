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

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.boschshc.internal.devices.BoschSHCBindingConstants;
import org.openhab.binding.boschshc.internal.services.cameraambientlight.dto.CameraAmbientLightServiceState;
import org.openhab.binding.boschshc.internal.services.camerafrontlight.dto.CameraFrontLightServiceState;
import org.openhab.binding.boschshc.internal.services.dto.OnOffState;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingTypeUID;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link OutdoorCamera2Handler}.
 * 
 * @author David Pace - Initial contribution
 *
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
public class OutdoorCamera2HandlerTest extends CameraHandlerTest {

    private @Captor @NonNullByDefault({}) ArgumentCaptor<CameraAmbientLightServiceState> ambientLightStateCaptor;
    private @Captor @NonNullByDefault({}) ArgumentCaptor<CameraFrontLightServiceState> frontLightStateCaptor;

    @Override
    protected CameraHandler createFixture() {
        return new OutdoorCamera2Handler(getThing());
    }

    @Override
    protected ThingTypeUID getThingTypeUID() {
        return BoschSHCBindingConstants.THING_TYPE_EYES_OUTDOOR_CAMERA_2;
    }

    @Test
    void testUpdateChannelsAmbientLight() {
        JsonElement jsonObject = JsonParser.parseString("{\"@type\":\"cameraAmbientLightState\",\"value\":\"ON\"}");
        getFixture().processUpdate("CameraAmbientLight", jsonObject);
        verify(getCallback()).stateUpdated(
                new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_AMBIENT_LIGHT), OnOffType.ON);

        jsonObject = JsonParser.parseString("{\"@type\":\"cameraAmbientLightState\",\"value\":\"OFF\"}");
        getFixture().processUpdate("CameraAmbientLight", jsonObject);
        verify(getCallback()).stateUpdated(
                new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_AMBIENT_LIGHT), OnOffType.OFF);
    }

    @Test
    void testUpdateChannelsFrontLight() {
        JsonElement jsonObject = JsonParser.parseString("{\"@type\":\"cameraFrontLightState\",\"value\":\"ON\"}");
        getFixture().processUpdate("CameraFrontLight", jsonObject);
        verify(getCallback()).stateUpdated(
                new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_FRONT_LIGHT), OnOffType.ON);

        jsonObject = JsonParser.parseString("{\"@type\":\"cameraFrontLightState\",\"value\":\"OFF\"}");
        getFixture().processUpdate("CameraFrontLight", jsonObject);
        verify(getCallback()).stateUpdated(
                new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_FRONT_LIGHT), OnOffType.OFF);
    }

    @Test
    void testHandleCommandAmbientLight() throws InterruptedException, TimeoutException, ExecutionException {
        getFixture().handleCommand(new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_AMBIENT_LIGHT),
                OnOffType.ON);
        verify(getBridgeHandler()).putState(eq(getDeviceID()), eq("CameraAmbientLight"),
                ambientLightStateCaptor.capture());
        CameraAmbientLightServiceState state = ambientLightStateCaptor.getValue();
        assertSame(OnOffState.ON, state.value);

        getFixture().handleCommand(new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_AMBIENT_LIGHT),
                OnOffType.OFF);
        verify(getBridgeHandler(), times(2)).putState(eq(getDeviceID()), eq("CameraAmbientLight"),
                ambientLightStateCaptor.capture());
        state = ambientLightStateCaptor.getValue();
        assertSame(OnOffState.OFF, state.value);
    }

    @Test
    void testHandleCommandFrontLight() throws InterruptedException, TimeoutException, ExecutionException {
        getFixture().handleCommand(new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_FRONT_LIGHT),
                OnOffType.ON);
        verify(getBridgeHandler()).putState(eq(getDeviceID()), eq("CameraFrontLight"), frontLightStateCaptor.capture());
        CameraFrontLightServiceState state = frontLightStateCaptor.getValue();
        assertSame(OnOffState.ON, state.value);

        getFixture().handleCommand(new ChannelUID(getThing().getUID(), BoschSHCBindingConstants.CHANNEL_FRONT_LIGHT),
                OnOffType.OFF);
        verify(getBridgeHandler(), times(2)).putState(eq(getDeviceID()), eq("CameraFrontLight"),
                frontLightStateCaptor.capture());
        state = frontLightStateCaptor.getValue();
        assertSame(OnOffState.OFF, state.value);
    }
}
