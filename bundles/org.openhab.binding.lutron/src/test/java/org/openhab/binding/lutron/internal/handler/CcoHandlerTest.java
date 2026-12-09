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

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lutron.internal.protocol.LutronCommandNew;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests how {@link CcoHandler} pulses an output on a LEAP bridge, which has no pulse command.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class CcoHandlerTest {
    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "leapbridge", "test");
    private static final ThingUID CCO_UID = new ThingUID("lutron", "cco", "test");

    private final LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);

    @Test
    void pulseClosesAndOpensTheOutput() {
        CcoHandler handler = createHandler(0.25);

        handler.handleCommand(new ChannelUID(CCO_UID, "switchstatus"), OnOffType.ON);

        assertEquals(List.of("#OUTPUT,12,1,100", "#OUTPUT,12,1,0"), sentCommands(2));
        handler.dispose();
    }

    @Test
    void disposeOpensAPulsedOutputAtOnce() {
        CcoHandler handler = createHandler(60);
        handler.handleCommand(new ChannelUID(CCO_UID, "switchstatus"), OnOffType.ON);

        handler.dispose();

        assertEquals(List.of("#OUTPUT,12,1,100", "#OUTPUT,12,1,0"), sentCommands(2));
    }

    private List<String> sentCommands(int count) {
        ArgumentCaptor<LutronCommandNew> commands = ArgumentCaptor.forClass(LutronCommandNew.class);
        verify(leapBridge, timeout(5_000).times(count)).sendCommand(commands.capture());
        return commands.getAllValues().stream().map(LutronCommandNew::lipCommand).toList();
    }

    private CcoHandler createHandler(double pulseSeconds) {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "cco"), CCO_UID).withBridge(BRIDGE_UID)
                .withConfiguration(new Configuration(
                        Map.of("integrationId", 12, "outputType", "Pulsed", "pulseLength", pulseSeconds)))
                .build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(leapBridge);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        CcoHandler handler = new CcoHandler(thing);
        handler.setCallback(callback);
        handler.initialize();
        return handler;
    }
}
