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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.openhab.binding.lutron.internal.protocol.LutronCommandNew;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ColorTuningStatus;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;

import com.google.gson.Gson;

/**
 * Tests the LEAP requests and channel states of {@link TunableLightHandler}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class TunableLightHandlerTest {
    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "leapbridge", "test");
    private static final ThingUID LIGHT_UID = new ThingUID("lutron", "tunablelight", "test");

    private final LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    @ParameterizedTest
    @CsvSource({ "SpectrumTune, true", "ColorTune, true", "WhiteTune, false" })
    void spectrumAndColorTuneUseSpectrumRequests(String controlType, boolean spectrum) {
        TunableLightHandler handler = createHandler(controlType);

        assertEquals(
                spectrum ? Request.goToSpectrumTuningLevel(985, 40, null) : Request.goToWhiteTuningLevel(985, 40, null),
                sent(handler, "lightlevel", new PercentType(40)));
        assertEquals(
                spectrum ? Request.goToSpectrumTuningLevel(985, null, Request.kelvinTuning(2700))
                        : Request.goToWhiteTuningLevel(985, null, 2700),
                sent(handler, "colortemperature", new QuantityType<>(2700, Units.KELVIN)));
        assertEquals(spectrum ? Request.goToSpectrumTuningLevel(985, null, Request.warmDimTuning(true))
                : Request.goToWarmDim(985, true), sent(handler, "warmdim", OnOffType.ON));
    }

    @Test
    void colorTemperatureInMiredIsSentInKelvin() {
        TunableLightHandler handler = createHandler("SpectrumTune");

        assertEquals(Request.goToSpectrumTuningLevel(985, null, Request.kelvinTuning(2500)),
                sent(handler, "colortemperature", new QuantityType<>(400, Units.MIRED)));
    }

    @Test
    void colorIsSentAsHueSaturationAndLevel() {
        TunableLightHandler handler = createHandler("SpectrumTune");

        assertEquals(Request.goToSpectrumTuningLevel(985, 60, Request.hsvTuning(150, 30)),
                sent(handler, "color", HSBType.valueOf("150,30,60")));
        assertEquals(Request.goToSpectrumTuningLevel(985, 0, null), sent(handler, "color", OnOffType.OFF));
    }

    @Test
    void colorTuningStatusUpdatesTheChannels() {
        TunableLightHandler handler = createHandler("SpectrumTune");
        handler.handleUpdate(LutronCommandType.OUTPUT, "1", "70");

        handler.handleColorTuning(status("""
                {"HSVTuningLevel":{"Hue":32,"Saturation":81},"WhiteTuningLevel":{"Kelvin":4000},\
                "CurveDimming":{"Curve":{"href":"/curve/1"}}}"""));

        verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "lightlevel"), new PercentType(70));
        verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "color"), HSBType.valueOf("32,81,70"));
        verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "colortemperature"),
                new QuantityType<>(4000, Units.KELVIN));
        verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "warmdim"), OnOffType.ON);
    }

    @Test
    void colorPushWithoutCurveDimmingSwitchesWarmDimOff() {
        TunableLightHandler handler = createHandler("SpectrumTune");
        handler.handleColorTuning(status("{\"CurveDimming\":{\"Curve\":{\"href\":\"/curve/1\"}}}"));
        handler.handleColorTuning(status("{\"HSVTuningLevel\":{\"Hue\":120,\"Saturation\":100}}"));

        InOrder order = inOrder(callback);
        order.verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "warmdim"), OnOffType.ON);
        order.verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "warmdim"), OnOffType.OFF);
    }

    @Test
    void nullCurveDimmingSwitchesWarmDimOff() {
        TunableLightHandler handler = createHandler("WhiteTune");
        handler.handleColorTuning(status("{\"WhiteTuningLevel\":{\"Kelvin\":2700},\"CurveDimming\":null}"));

        verify(callback).stateUpdated(new ChannelUID(LIGHT_UID, "warmdim"), OnOffType.OFF);
    }

    @Test
    void whiteTuneHasNoColorChannel() {
        createHandler("WhiteTune");

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        assertNull(updated.getValue().getChannel("color"));
        assertNotNull(updated.getValue().getChannel("colortemperature"));
    }

    @Test
    void colorChannelComesBackWhenTheZoneIsNoLongerWhiteTune() {
        when(callback.createChannelBuilder(any(ChannelUID.class), any(ChannelTypeUID.class)))
                .thenAnswer(invocation -> ChannelBuilder.create((ChannelUID) invocation.getArgument(0))
                        .withType(invocation.getArgument(1)));
        TunableLightHandler handler = new TunableLightHandler(ThingBuilder
                .create(new ThingTypeUID("lutron", "tunablelight"), LIGHT_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 985, "controlType", "SpectrumTune")))
                .withChannel(ChannelBuilder.create(new ChannelUID(LIGHT_UID, "lightlevel")).build()).build());
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        handler.setCallback(callback);

        handler.initialize();

        ArgumentCaptor<Thing> updated = ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        assertEquals("system:color",
                String.valueOf(Objects.requireNonNull(updated.getValue().getChannel("color")).getChannelTypeUID()));
    }

    private static ColorTuningStatus status(String json) {
        return Objects.requireNonNull(new Gson().fromJson(json, ColorTuningStatus.class));
    }

    private String sent(TunableLightHandler handler, String channel, Command command) {
        clearInvocations(leapBridge);
        handler.handleCommand(new ChannelUID(LIGHT_UID, channel), command);
        ArgumentCaptor<LutronCommandNew> sent = ArgumentCaptor.forClass(LutronCommandNew.class);
        verify(leapBridge).sendCommand(sent.capture());
        LeapCommand leap = sent.getValue().leapCommand(leapBridge, 985);
        return String.valueOf(leap);
    }

    @ParameterizedTest
    @CsvSource({ "true, OFFLINE, CONFIGURATION_ERROR", "false, UNKNOWN, NONE" })
    void onlyAProcessorRunsATunableLight(boolean nonProcessor, ThingStatus expected, ThingStatusDetail detail) {
        when(leapBridge.isKnownNonProcessor()).thenReturn(nonProcessor);
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "tunablelight"), LIGHT_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 985, "controlType", "WhiteTune"))).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        TunableLightHandler handler = new TunableLightHandler(thing);
        handler.setCallback(callback);

        handler.initialize();

        ArgumentCaptor<ThingStatusInfo> status = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class), status.capture());
        assertEquals(expected, status.getValue().getStatus());
        assertEquals(detail, status.getValue().getStatusDetail());
    }

    private TunableLightHandler createHandler(String controlType) {
        ThingBuilder builder = ThingBuilder.create(new ThingTypeUID("lutron", "tunablelight"), LIGHT_UID)
                .withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(Map.of("integrationId", 985, "controlType", controlType)));
        for (String channel : new String[] { "lightlevel", "color", "colortemperature", "warmdim" }) {
            builder.withChannel(ChannelBuilder.create(new ChannelUID(LIGHT_UID, channel)).build());
        }
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        TunableLightHandler handler = new TunableLightHandler(builder.build());
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }
}
