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
package org.openhab.binding.ecovacs.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.openhab.binding.ecovacs.internal.EcovacsBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ecovacs.internal.EcovacsDynamicStateDescriptionProvider;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.AbstractNoResponseCommand.Nothing;
import org.openhab.binding.ecovacs.internal.api.commands.SetDefaultCleanPassesCommand;
import org.openhab.binding.ecovacs.internal.api.commands.SpotAreaCleaningCommand;
import org.openhab.binding.ecovacs.internal.api.impl.ProtocolVersion;
import org.openhab.binding.ecovacs.internal.api.model.DeviceCapability;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;

import com.google.gson.Gson;

/**
 * Tests outgoing vacuum commands.
 *
 * @author Stefan Höhn - Initial contribution
 */
@NonNullByDefault
class EcovacsVacuumHandlerTest {

    @Test
    void updatesDefaultRoomCleaningPassesOnlyAfterSuccessfulCommand() throws Exception {
        ThingUID thingUID = new ThingUID(THING_TYPE_VACUUM, "test");
        EcovacsVacuumHandler handler = new EcovacsVacuumHandler(mock(Thing.class), mock(TranslationProvider.class),
                mock(LocaleProvider.class), mock(EcovacsDynamicStateDescriptionProvider.class));
        EcovacsDevice device = mock(EcovacsDevice.class);
        handler.device = device;
        when(device.hasCapability(DeviceCapability.SPOT_AREA_CLEANING)).thenReturn(true);
        when(device.sendCommand(any(SetDefaultCleanPassesCommand.class)))
                .thenThrow(new EcovacsApiException("Device rejected setting")).thenReturn(mock(Nothing.class));
        ChannelUID passesChannel = new ChannelUID(thingUID, CHANNEL_ID_CLEANING_PASSES);
        ChannelUID commandChannel = new ChannelUID(thingUID, CHANNEL_ID_COMMAND);
        StringType cleanRoom = new StringType(CMD_SPOT_AREA + ":A");

        handler.handleCommand(passesChannel, new DecimalType(2));
        handler.handleCommand(commandChannel, cleanRoom);
        handler.handleCommand(passesChannel, new DecimalType(2));
        handler.handleCommand(commandChannel, cleanRoom);

        var roomCommands = ArgumentCaptor.forClass(SpotAreaCleaningCommand.class);
        verify(device, times(2)).sendCommand(roomCommands.capture());
        Gson gson = new Gson();
        List<Integer> passes = roomCommands.getAllValues().stream()
                .map(command -> command.getJsonPayload(ProtocolVersion.JSON_V2, gson).getAsJsonObject()
                        .getAsJsonObject("body").getAsJsonObject("data").getAsJsonObject("content").get("count")
                        .getAsInt())
                .toList();
        assertEquals(List.of(1, 2), passes);
    }
}
