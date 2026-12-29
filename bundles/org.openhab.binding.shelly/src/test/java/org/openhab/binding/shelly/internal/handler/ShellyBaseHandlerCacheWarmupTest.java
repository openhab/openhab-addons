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
package org.openhab.binding.shelly.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYPLUS1PM;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusSensor;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusSensor.ShellySensorState;
import org.openhab.binding.shelly.internal.util.ShellyChannelCache;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.slf4j.LoggerFactory;

/**
 * Tests that every initialization of the same handler instance restarts the warm-up of the channel cache and creates
 * missing channels again.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault({})
@SuppressWarnings("null")
class ShellyBaseHandlerCacheWarmupTest {
    private static final String RELAY_OUTPUT = "relay#output";
    private static final int WARMUP_CYCLES = UPDATE_SETTINGS_INTERVAL_SECONDS / UPDATE_STATUS_INTERVAL_SECONDS;

    private final ShellyThingInterface publisher = mock(ShellyThingInterface.class);
    private ShellyBaseHandler handler;
    private ShellyChannelCache cache;
    private ShellyApiInterface api;

    @BeforeEach
    void setUp() throws Exception {
        when(publisher.getThingName()).thenReturn("test");
        cache = new ShellyChannelCache(publisher);

        handler = mock(ShellyBaseHandler.class, CALLS_REAL_METHODS);
        api = mock(ShellyApiInterface.class);
        when(api.getDeviceInfo()).thenThrow(new ShellyApiException("stop after cache handling"));
        Thing thing = mock(Thing.class);
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_SHELLYPLUS1PM);
        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));

        setField("api", api);
        setField("logger", LoggerFactory.getLogger(ShellyBaseHandler.class));
        setField("initLock", new Object());
        setField("channelLock", new Object());
        setField("thing", thing);
        setField("thingName", "test");
        setField("stats", new ShellyDeviceStats());
        setField("cache", cache);
        setField("lastWakeupReason", new AtomicReference<>(""));
        setField("lastAlarmReport", new AtomicReference<>());
        setField("vibrationFilter", new AtomicInteger());
        setField("statusRefreshRunning", new AtomicBoolean());
        setField("skipCount", Integer.MAX_VALUE); // only count the cycles, never poll the device
        handler.profile = new ShellyDeviceProfile(THING_TYPE_SHELLYPLUS1PM);
    }

    @Test
    void cacheIsEnabledAfterWarmup() {
        runStatusCycles(WARMUP_CYCLES - 1);
        assertFalse(cache.isEnabled());

        runStatusCycles(1);
        assertTrue(cache.isEnabled());
    }

    /**
     * Core re-initializes the same handler when the Thing is updated. The dynamic channels may be missing again, so an
     * unchanged relay state has to be republished as on a cold start.
     */
    @Test
    void reinitializationRepublishesUnchangedOnOff() {
        runStatusCycles(WARMUP_CYCLES);
        cache.updateChannel(RELAY_OUTPUT, OnOffType.ON);
        clearInvocations(publisher);

        assertThrows(ShellyApiException.class, handler::initializeThing);

        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        verify(publisher, times(2)).publishState(RELAY_OUTPUT, OnOffType.ON);
    }

    @Test
    void reinitializationRestartsFullWarmup() {
        runStatusCycles(WARMUP_CYCLES + 5);
        assertTrue(cache.isEnabled());

        assertThrows(ShellyApiException.class, handler::initializeThing);

        runStatusCycles(WARMUP_CYCLES - 1);
        assertFalse(cache.isEnabled());

        runStatusCycles(1);
        assertTrue(cache.isEnabled());
    }

    /**
     * A Thing which was updated from a .things file comes without the dynamic channels, they have to be added again
     * even
     * though the handler has already created them for the previous Thing.
     */
    @Test
    void reinitializationCreatesMissingChannelsAgain() throws Exception {
        Thing updatedThing = ThingBuilder.create(THING_TYPE_SHELLYPLUS1PM, "test").build();
        updatedThing.setStatusInfo(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        setField("thing", updatedThing);
        setField("callback", mock(ThingHandlerCallback.class));
        setField("channelsCreated", true);
        ChannelUID relayOutput = new ChannelUID(updatedThing.getUID(), RELAY_OUTPUT);
        Channel channel = ChannelBuilder.create(relayOutput, "Switch").build();

        assertThrows(ShellyApiException.class, handler::initializeThing);
        handler.updateChannelDefinitions(new HashMap<>(Map.of(RELAY_OUTPUT, channel)));

        assertNotNull(handler.getThing().getChannel(relayOutput));
    }

    /**
     * A status cycle which was already running when the initialization started must not mark the channels as created,
     * otherwise the initialization would skip them.
     */
    @Test
    void overlappingStatusCycleDoesNotMarkChannelsCreated() throws Exception {
        doReturn(false).when(handler).updateChannel(anyString(), anyString(), any());
        doNothing().when(handler).fillDeviceStatus(any(), anyBoolean());
        doReturn(false).when(handler).updateInputs(any());
        Method updateAllChannels = ShellyBaseHandler.class.getDeclaredMethod("updateAllChannels",
                ShellySettingsStatus.class);
        updateAllChannels.setAccessible(true);

        try (MockedStatic<ShellyComponents> components = mockStatic(ShellyComponents.class)) {
            updateAllChannels.invoke(handler, new ShellySettingsStatus());
            assertTrue(handler.areChannelsCreated());

            doAnswer(invocation -> {
                assertThrows(ShellyApiException.class, handler::initializeThing);
                return false;
            }).when(handler).updateDeviceStatus(any());
            updateAllChannels.invoke(handler, new ShellySettingsStatus());
            assertFalse(handler.areChannelsCreated());
        }
    }

    /**
     * Values are republished during the warm-up, but an unchanged wakeup reason is not a new event.
     */
    @Test
    void unchangedWakeupReasonTriggersOneEventDuringWarmup() {
        doNothing().when(handler).postEvent(anyString(), anyBoolean());

        handler.updateWakeupReason(List.of("alarm"));
        handler.updateWakeupReason(List.of("alarm"));
        verify(handler, times(1)).postEvent("ALARM", true);

        handler.updateWakeupReason(List.of("sensor"));
        verify(handler, times(1)).postEvent("SENSOR", true);
    }

    @Test
    void unchangedSensorErrorTriggersOneEventDuringWarmup() throws Exception {
        doNothing().when(handler).postEvent(anyString(), anyBoolean());
        setField("channelsCreated", true);
        handler.profile.isSensor = true;
        ShellyStatusSensor sensorStatus = new ShellyStatusSensor();
        sensorStatus.sensor = new ShellySensorState();
        sensorStatus.sensor.isValid = true;
        sensorStatus.sensor.state = "open";
        sensorStatus.sensorError = "1";
        when(api.getSensorStatus()).thenReturn(sensorStatus);

        ShellyComponents.updateSensors(handler, new ShellySettingsStatus());
        ShellyComponents.updateSensors(handler, new ShellySettingsStatus());

        verify(handler, times(1)).postEvent("1", true);
    }

    private void runStatusCycles(int count) {
        for (int i = 0; i < count; i++) {
            handler.refreshStatus();
        }
    }

    private void setField(String fieldName, Object value) throws Exception {
        for (Class<?> c = handler.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(handler, value);
                return;
            } catch (NoSuchFieldException e) {
                continue;
            }
        }
        throw new NoSuchFieldException(fieldName);
    }
}
