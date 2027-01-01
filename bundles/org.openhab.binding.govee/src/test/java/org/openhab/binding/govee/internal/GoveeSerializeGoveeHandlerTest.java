/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.govee.internal;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Arrays;
import java.util.List;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.openhab.binding.govee.internal.model.StatusResponse;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * @author Leo Siepel - Initial contribution
 */
@NonNullByDefault
public class GoveeSerializeGoveeHandlerTest {

    private static final Gson GSON = new Gson();
    private final String invalidValueJsonString = "{\"msg\": {\"cmd\": \"devStatus\", \"data\": {\"onOff\": 0, \"brightness\": 100, \"color\": {\"r\": 1, \"g\": 10, \"b\": 0}, \"colorTemInKelvin\": 9070}}}";

    private final String offBlackJsonString = "{\"msg\": {\"cmd\": \"devStatus\", \"data\": {\"onOff\": 0, \"brightness\": 0, \"color\": {\"r\": 0, \"g\": 0, \"b\": 0}, \"colorTemInKelvin\": 0}}}";

    private final String onJsonString = "{\"msg\": {\"cmd\": \"devStatus\", \"data\": {\"onOff\": 1, \"brightness\": 50, \"color\": {\"r\": 255, \"g\": 255, \"b\": 255}, \"colorTemInKelvin\": 4000}}}";

    private static final String DEVICE_ID = "7D:31:C3:35:33:33:44:15";
    private static final Configuration CONFIG = createConfig(true);
    private static final Configuration BAD_CONFIG = createConfig(false);

    private static Configuration createConfig(boolean returnValid) {
        final Configuration config = new Configuration();
        if (returnValid) {
            config.put("hostname", "1.2.3.4");
            config.put(GoveeBindingConstants.DEVICE_ID, DEVICE_ID);
        }
        return config;
    }

    @Test
    public void testLegacyDeviceIdConfigurationFallback() {
        final Configuration legacyConfig = new Configuration();
        legacyConfig.put("hostname", "1.2.3.4");
        legacyConfig.put(GoveeBindingConstants.LEGACY_DEVICE_ID, DEVICE_ID);
        final Thing thing = mockThing(true);
        when(thing.getConfiguration()).thenReturn(legacyConfig);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        try {
            verify(thing).setProperty(GoveeBindingConstants.DEVICE_ID, DEVICE_ID);
            verify(callback).statusUpdated(eq(thing), argThat(arg -> arg.getStatus().equals(ThingStatus.UNKNOWN)));
        } finally {
            handler.dispose();
        }
    }

    private static Thing mockThing(boolean withConfiguration) {
        final Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID(GoveeBindingConstants.THING_TYPE_LIGHT, "govee-test-thing"));
        when(thing.getConfiguration()).thenReturn(withConfiguration ? CONFIG : BAD_CONFIG);

        final List<Channel> channelList = Arrays.asList(
                mockChannel(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR), //
                mockChannel(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE), //
                mockChannel(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS));

        when(thing.getChannels()).thenReturn(channelList);
        return thing;
    }

    private static Channel mockChannel(final ThingUID thingId, final String channelId) {
        final Channel channel = Mockito.mock(Channel.class);
        when(channel.getUID()).thenReturn(new ChannelUID(thingId, channelId));
        return channel;
    }

    private static GoveeHandlerMock createAndInitHandler(final ThingHandlerCallback callback, final Thing thing) {
        CommunicationManager communicationManager = mock(CommunicationManager.class);
        GoveeStateDescriptionProvider stateDescriptionProvider = mock(GoveeStateDescriptionProvider.class);

        final GoveeHandlerMock handler = spy(
                new GoveeHandlerMock(thing, communicationManager, stateDescriptionProvider));

        handler.setCallback(callback);
        handler.initialize();

        return handler;
    }

    private static State getState(final int input, Unit<?> unit) {
        return new QuantityType<>(input, unit);
    }

    @Test
    public void testInvalidConfiguration() {
        final Thing thing = mockThing(false);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        try {
            verify(callback).statusUpdated(eq(thing), argThat(arg -> arg.getStatus().equals(ThingStatus.OFFLINE)
                    && arg.getStatusDetail().equals(ThingStatusDetail.CONFIGURATION_ERROR)));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testOnlyStatusResponseMarksThingOnline() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        try {
            verify(callback, never()).statusUpdated(eq(thing),
                    argThat(arg -> arg.getStatus().equals(ThingStatus.ONLINE)));

            handler.handleIncomingStatus(invalidValueJsonString);

            verify(callback).statusUpdated(eq(thing), argThat(arg -> arg.getStatus().equals(ThingStatus.ONLINE)));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testInvalidResponseMessage() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        // inject StatusResponseMessage
        StatusResponse statusMessage = GSON.fromJson(invalidValueJsonString, StatusResponse.class);
        handler.updateDeviceState(statusMessage);

        try {
            verify(callback).statusUpdated(eq(thing), argThat(arg -> arg.getStatus().equals(ThingStatus.UNKNOWN)));

            verify(callback).stateUpdated(new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR),
                    new HSBType(new DecimalType(114), new PercentType(100), new PercentType(0)));

            verify(callback).stateUpdated(
                    new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE),
                    new PercentType(100));

            verify(callback).stateUpdated(
                    new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS),
                    getState(9000, Units.KELVIN));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testLinkingChannelRepublishesUnchangedState() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);
        final ChannelUID color = new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR);
        final ChannelUID colorTemperature = new ChannelUID(thing.getUID(),
                GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS);
        final ChannelUID colorTemperaturePercent = new ChannelUID(thing.getUID(),
                GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE);

        try {
            handler.handleIncomingStatus(onJsonString);
            handler.handleIncomingStatus(onJsonString);
            verify(callback).stateUpdated(eq(color), any(State.class));
            verify(callback).stateUpdated(eq(colorTemperature), any(State.class));

            handler.channelLinked(color);
            handler.handleIncomingStatus(onJsonString);
            verify(callback, times(2)).stateUpdated(eq(color), any(State.class));
            verify(callback).stateUpdated(eq(colorTemperature), any(State.class));

            handler.handleIncomingStatus(onJsonString);
            verify(callback, times(2)).stateUpdated(eq(color), any(State.class));
            verify(callback).stateUpdated(eq(colorTemperature), any(State.class));
            verify(callback).stateUpdated(eq(colorTemperaturePercent), any(State.class));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testRefreshRepublishesOnlyRequestedColorTemperatureChannel() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);
        final ChannelUID color = new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR);
        final ChannelUID percent = new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE);
        final ChannelUID absolute = new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS);

        try {
            handler.handleIncomingStatus(onJsonString);

            handler.handleCommand(absolute, RefreshType.REFRESH);
            handler.handleIncomingStatus(onJsonString);
            verify(callback).stateUpdated(eq(color), any(State.class));
            verify(callback).stateUpdated(eq(percent), any(State.class));
            verify(callback, times(2)).stateUpdated(absolute, getState(4000, Units.KELVIN));

            handler.handleCommand(percent, RefreshType.REFRESH);
            handler.handleIncomingStatus(onJsonString);
            verify(callback).stateUpdated(eq(color), any(State.class));
            verify(callback, times(2)).stateUpdated(eq(percent), any(State.class));
            verify(callback, times(2)).stateUpdated(eq(absolute), any(State.class));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testRefreshAnsweredByChangedStatusIsNotRepeated() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);
        final List<ChannelUID> channels = thing.getChannels().stream().map(Channel::getUID).toList();

        try {
            handler.handleIncomingStatus(onJsonString);

            channels.forEach(channel -> handler.handleCommand(channel, RefreshType.REFRESH));
            handler.handleIncomingStatus(offBlackJsonString);
            handler.handleIncomingStatus(offBlackJsonString);

            channels.forEach(channel -> verify(callback, times(2)).stateUpdated(eq(channel), any(State.class)));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testChangedKelvinRangeIsAppliedToUnchangedStatus() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);
        final ChannelUID percent = new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE);
        final Configuration changedConfig = createConfig(true);
        changedConfig.put(GoveeBindingConstants.PROPERTY_COLOR_TEMPERATURE_MAX, 6000);
        final Thing changedThing = mockThing(true);
        when(changedThing.getConfiguration()).thenReturn(changedConfig);

        try {
            handler.handleIncomingStatus(onJsonString);
            verify(callback).stateUpdated(percent, new PercentType(29));

            handler.thingUpdated(changedThing);
            handler.handleIncomingStatus(onJsonString);
            verify(callback).stateUpdated(percent, new PercentType(50));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testUnchangedOutOfRangeColorTemperatureIsPublishedOnce() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        try {
            handler.handleIncomingStatus(invalidValueJsonString);
            handler.handleIncomingStatus(invalidValueJsonString);

            verify(callback).stateUpdated(
                    new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS),
                    getState(9000, Units.KELVIN));
        } finally {
            handler.dispose();
        }
    }

    @Test
    public void testFirstStatusOfSwitchedOffBlackLightIsPublished() {
        final Thing thing = mockThing(true);
        final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        final GoveeHandlerMock handler = createAndInitHandler(callback, thing);

        try {
            handler.handleIncomingStatus(offBlackJsonString);

            verify(callback).stateUpdated(eq(new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR)),
                    any(State.class));
            verify(callback).stateUpdated(
                    new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE), UnDefType.UNDEF);
            verify(callback).stateUpdated(
                    new ChannelUID(thing.getUID(), GoveeBindingConstants.CHANNEL_COLOR_TEMPERATURE_ABS),
                    UnDefType.UNDEF);
        } finally {
            handler.dispose();
        }
    }
}
