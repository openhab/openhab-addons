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

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYTRV;

import java.lang.reflect.Field;
import java.net.ConnectException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyApiInterface;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.provider.ShellyTranslationProvider;
import org.openhab.binding.shelly.internal.util.ShellyChannelCache;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;

/**
 * Tests that only the latest target temperature is retried when the TRV was unreachable.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault({})
class ShellyBaseHandlerTrvSetpointTest {
    private static final ChannelUID TARGET_TEMP = new ChannelUID(new ThingUID(THING_TYPE_SHELLYTRV, "test"),
            CHANNEL_GROUP_CONTROL, CHANNEL_CONTROL_SETTEMP);

    private final ShellyApiInterface api = mock(ShellyApiInterface.class);
    private ShellyBaseHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = mock(ShellyBaseHandler.class, CALLS_REAL_METHODS);
        Thing thing = mock(Thing.class);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_SHELLYTRV);
        when(api.getStatus()).thenReturn(new ShellySettingsStatus());

        setField("api", api);
        setField("logger", LoggerFactory.getLogger(ShellyBaseHandler.class));
        setField("messages", mock(ShellyTranslationProvider.class));
        setField("cache", mock(ShellyChannelCache.class));
        setField("stats", new ShellyDeviceStats());
        setField("vibrationFilter", new AtomicInteger());
        setField("statusRefreshRunning", new AtomicBoolean());
        setField("pendingTrvTargetTemp", new AtomicReference<>());
        setField("trvSetpointLock", new Object());
        setField("skipCount", 1);
        handler.profile = new ShellyDeviceProfile(THING_TYPE_SHELLYTRV);
        handler.profile.initialized = true;

        doReturn(thing).when(handler).getThing();
        // skips the status update of the Thing, which isn't relevant here
        doReturn(ThingStatusDetail.FIRMWARE_UPDATING).when(handler).getThingStatusDetail();
        doReturn(UnDefType.NULL).when(handler).getChannelValue(anyString(), anyString());
        doReturn(false).when(handler).updateChannel(anyString(), anyString(), any());
        doReturn(false).when(handler).updateDeviceStatus(any());
        doReturn(false).when(handler).updateInputs(any());
        doNothing().when(handler).fillDeviceStatus(any(), anyBoolean());
        doNothing().when(handler).restartWatchdog();
        setField("watchdog", System.currentTimeMillis() / 1000.0);
    }

    @Test
    void failedSetpointIsSentOnNextPoll() throws Exception {
        doThrow(unreachable()).doNothing().when(api).setValveTemperature(0, 20);

        setTargetTemp(20);
        poll();
        poll();

        verify(api, times(2)).setValveTemperature(0, 20);
    }

    @Test
    void newerSuccessfulSetpointIsNotOverwrittenByFailedOne() throws Exception {
        doThrow(unreachable()).doNothing().when(api).setValveTemperature(0, 20);

        setTargetTemp(20);
        setTargetTemp(22);
        poll();

        InOrder order = inOrder(api);
        order.verify(api).setValveTemperature(0, 20);
        order.verify(api).setValveTemperature(0, 22);
        order.verify(api, never()).setValveTemperature(anyInt(), anyDouble());
    }

    @Test
    void newerSetpointDuringFailingRetryIsNotOverwritten() throws Exception {
        doThrow(unreachable()).doAnswer(invocation -> {
            setTargetTemp(22);
            throw unreachable();
        }).doNothing().when(api).setValveTemperature(0, 20);

        setTargetTemp(20);
        poll();
        poll();

        verify(api, times(2)).setValveTemperature(0, 20);
        verify(api, times(1)).setValveTemperature(0, 22);
    }

    @Test
    void onlyLatestOfSeveralFailedSetpointsIsRetried() throws Exception {
        doThrow(unreachable()).doNothing().when(api).setValveTemperature(0, 20);
        doThrow(unreachable()).doNothing().when(api).setValveTemperature(0, 22);

        setTargetTemp(20);
        setTargetTemp(22);
        poll();

        verify(api, times(1)).setValveTemperature(0, 20);
        verify(api, times(2)).setValveTemperature(0, 22);
    }

    @Test
    void queuedSetpointIsSentBeforeStatusIsRead() throws Exception {
        doThrow(unreachable()).doNothing().when(api).setValveTemperature(0, 20);

        setTargetTemp(20);
        poll();

        // the command fails, the poll sends the queued target again before reading the status
        InOrder order = inOrder(api);
        order.verify(api, times(2)).setValveTemperature(0, 20);
        order.verify(api).getStatus();
    }

    @Test
    void rejectedSetpointIsNotRetried() throws Exception {
        doThrow(new ShellyApiException("rejected")).when(api).setValveTemperature(0, 20);

        setTargetTemp(20);
        poll();

        verify(api, times(1)).setValveTemperature(0, 20);
    }

    private void setTargetTemp(double temp) {
        handler.handleCommand(TARGET_TEMP, new DecimalType(temp));
    }

    private void poll() {
        handler.scheduledUpdates = 1; // a wakeup requests the update
        try (MockedStatic<ShellyComponents> components = mockStatic(ShellyComponents.class);
                MockedStatic<ShellyChannelMigration> migration = mockStatic(ShellyChannelMigration.class)) {
            handler.refreshStatus();
        }
    }

    private static ShellyApiException unreachable() {
        return new ShellyApiException(new ConnectException("device is asleep"));
    }

    private void setField(String fieldName, Object value) throws Exception {
        Field f = ShellyBaseHandler.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(handler, value);
    }
}
