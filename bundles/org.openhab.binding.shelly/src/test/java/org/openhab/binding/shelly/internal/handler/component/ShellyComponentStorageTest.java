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
package org.openhab.binding.shelly.internal.handler.component;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYPLUSCAMERA;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsStatus;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2StatusJsonDTO.Shelly2DeviceStatus.Shelly2DeviceStatusResult;
import org.openhab.binding.shelly.internal.api2.dto.ShellyStorageJsonDTO.Shelly2DeviceStatusStorage;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.binding.shelly.internal.provider.ShellyChannelDefinitions;
import org.openhab.binding.shelly.internal.provider.ShellyTranslationProvider;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

/**
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null", "unchecked" })
public class ShellyComponentStorageTest {

    @BeforeAll
    static void initChannelDefinitions() {
        ShellyTranslationProvider messages = mock(ShellyTranslationProvider.class);
        when(messages.get(anyString(), any(Object[].class))).thenAnswer(i -> i.getArgument(0));
        new ShellyChannelDefinitions(messages);
    }

    private ShellyThingInterface newHandler() {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID(THING_TYPE_SHELLYPLUSCAMERA, "test"));
        ShellyThingInterface handler = mock(ShellyThingInterface.class);
        when(handler.getThing()).thenReturn(thing);
        return handler;
    }

    private static Shelly2DeviceStatusStorage newStorage(boolean present, boolean active, long size, long free) {
        Shelly2DeviceStatusStorage storage = new Shelly2DeviceStatusStorage();
        storage.present = present;
        storage.active = active;
        storage.fsSize = size;
        storage.fsFree = free;
        return storage;
    }

    @Test
    void mountedCardCreatesChannelsAndPublishesCapacity() {
        ShellyThingInterface handler = newHandler();
        ShellySettingsStatus status = new ShellySettingsStatus();
        status.storage = newStorage(true, true, 125039345664L, 125039017984L);

        ShellyComponentStorage.updateChannels(handler, status);

        ArgumentCaptor<Map<String, Channel>> captor = ArgumentCaptor.forClass(Map.class);
        verify(handler).updateThingChannels(eq(Map.of()), captor.capture());
        assertEquals(3, captor.getValue().size());
        verify(handler).updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_STATE,
                new StringType(ShellyComponentStorage.STATE_READY));
        verify(handler).updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_SIZE,
                new QuantityType<>(125039345664L, Units.BYTE));
        verify(handler).updateChannel(CHANNEL_GROUP_DEV_STATUS, CHANNEL_DEVST_STORAGE_FREE,
                new QuantityType<>(125039017984L, Units.BYTE));
    }

    @Test
    void deviceWithoutStorageGetsNoChannels() {
        ShellyThingInterface handler = newHandler();

        ShellyComponentStorage.updateChannels(handler, new ShellySettingsStatus());

        verify(handler, never()).updateThingChannels(any(), any());
        verify(handler, never()).updateChannel(anyString(), anyString(), any());
    }

    @Test
    void stateReflectsErrorPresenceAndMount() {
        Shelly2DeviceStatusStorage storage = newStorage(true, false, 0, 0);
        storage.errors = List.of("needs_formatting");
        assertEquals("needs_formatting", ShellyComponentStorage.getState(storage));
        assertEquals(ShellyComponentStorage.STATE_INACTIVE,
                ShellyComponentStorage.getState(newStorage(true, false, 0, 0)));
        assertEquals(ShellyComponentStorage.STATE_MISSING,
                ShellyComponentStorage.getState(newStorage(false, false, 0, 0)));
    }

    @Test
    void onlyFullStatusIsTakenOver() {
        ShellySettingsStatus status = new ShellySettingsStatus();
        Shelly2DeviceStatusResult result = new Shelly2DeviceStatusResult();
        result.storage0 = newStorage(true, true, 1, 1);

        ShellyComponentStorage.fillStatus(status, result, false);
        assertNull(status.storage);

        ShellyComponentStorage.fillStatus(status, result, true);
        assertSame(result.storage0, status.storage);
    }
}
