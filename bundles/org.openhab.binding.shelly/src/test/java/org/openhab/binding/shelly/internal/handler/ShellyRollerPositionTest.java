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
package org.openhab.binding.shelly.internal.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLY25_ROLLER;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.*;

import java.lang.reflect.Field;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyRollerStatus;
import org.openhab.binding.shelly.internal.util.ShellyChannelCache;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tests when the position of a roller is published after a command.
 *
 * @author Thomas Lauterbach - Initial contribution
 */
@NonNullByDefault({})
class ShellyRollerPositionTest {
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_SHELLY25_ROLLER, "test");
    private static final String GROUP = CHANNEL_GROUP_ROL_CONTROL;
    private static final String CONTROL = GROUP + "#" + CHANNEL_ROL_CONTROL_CONTROL;
    private static final String POSITION = GROUP + "#" + CHANNEL_ROL_CONTROL_POS;

    @ParameterizedTest
    @ValueSource(strings = { SHELLY_RSTATE_CLOSE, "closing" })
    void rollerReturningToPreviousPositionIsPublishedAfterMoving(String movingState) throws Exception {
        ShellyRelayHandler handler = prepareHandler();
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);
        verify(handler).publishState(eq(POSITION), eq(percent(100)));
        clearInvocations(handler);

        reports(handler, movingState, 100);
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);

        verify(handler).publishState(eq(CONTROL), eq(percent(0)));
        verify(handler).publishState(eq(POSITION), eq(percent(100)));
    }

    @ParameterizedTest
    @ValueSource(strings = { CHANNEL_ROL_CONTROL_CONTROL, CHANNEL_ROL_CONTROL_POS })
    void oldPositionReportedBeforeRollerStartsMovingIsNotPublished(String channel) throws Exception {
        ShellyRelayHandler handler = prepareHandler();
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);
        clearInvocations(handler);

        handler.handleDeviceCommand(new ChannelUID(THING_UID, GROUP, channel), new PercentType(0));
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);

        verify(handler, never()).publishState(eq(CONTROL), any(State.class));
        verify(handler, never()).publishState(eq(POSITION), any(State.class));
    }

    @ParameterizedTest
    @ValueSource(strings = { CHANNEL_ROL_CONTROL_CONTROL, CHANNEL_ROL_CONTROL_POS })
    void refreshWhileMovingStillReturnsLastReportedPosition(String channel) throws Exception {
        ShellyRelayHandler handler = prepareHandler();
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        setField(BaseThingHandler.class, handler, "thing", thing);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        handler.setCallback(callback);
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);
        reports(handler, SHELLY_RSTATE_CLOSE, 100);

        ChannelUID channelUID = new ChannelUID(THING_UID, GROUP, channel);
        handler.handleCommand(channelUID, RefreshType.REFRESH);

        verify(callback).stateUpdated(eq(channelUID), eq(percent(CHANNEL_ROL_CONTROL_POS.equals(channel) ? 100 : 0)));
    }

    @Test
    void unchangedPositionIsNotPublishedWithoutCommand() throws Exception {
        ShellyRelayHandler handler = prepareHandler();
        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);
        clearInvocations(handler);

        reports(handler, SHELLY_ALWD_ROLLER_TURN_STOP, 100);

        verify(handler, never()).publishState(eq(CONTROL), any(State.class));
        verify(handler, never()).publishState(eq(POSITION), any(State.class));
    }

    private static State percent(int value) {
        return new QuantityType<>((double) value, Units.PERCENT);
    }

    private static void reports(ShellyRelayHandler handler, String state, int position) throws Exception {
        ShellyRollerStatus status = new ShellyRollerStatus();
        status.isValid = true;
        status.state = state;
        status.currentPos = position;
        ShellyComponents.updateRoller(handler, status, 0);
    }

    private static ShellyRelayHandler prepareHandler() throws Exception {
        ShellyRelayHandler handler = mock(ShellyRelayHandler.class, CALLS_REAL_METHODS);
        ShellyDeviceProfile profile = new ShellyDeviceProfile(THING_TYPE_SHELLY25_ROLLER);
        profile.isRoller = true;
        profile.numRollers = 1;
        ShellyChannelCache cache = new ShellyChannelCache(handler);
        cache.enable();
        Logger logger = LoggerFactory.getLogger(ShellyRollerPositionTest.class);
        setField(ShellyBaseHandler.class, handler, "logger", logger);
        setField(ShellyRelayHandler.class, handler, "logger", logger);
        setField(ShellyBaseHandler.class, handler, "api", mock(ShellyApiInterface.class));
        setField(ShellyBaseHandler.class, handler, "profile", profile);
        setField(ShellyBaseHandler.class, handler, "cache", cache);
        doReturn(true).when(handler).requestUpdates(anyInt(), anyBoolean());
        doNothing().when(handler).publishState(anyString(), any(State.class));
        return handler;
    }

    private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
