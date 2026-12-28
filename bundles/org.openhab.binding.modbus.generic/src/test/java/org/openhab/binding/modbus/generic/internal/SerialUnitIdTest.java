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
package org.openhab.binding.modbus.generic.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.modbus.internal.handler.ModbusSerialThingHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.transport.modbus.ModbusCommunicationInterface;
import org.openhab.core.io.transport.modbus.ModbusManager;
import org.openhab.core.io.transport.modbus.PollTask;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;

/**
 * Check the unit IDs handed to the serial transport without opening a physical port.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
class SerialUnitIdTest {
    @Test
    void serialChildrenInheritOrOverrideTheUnitOnReadsAndWrites() {
        var port = new ThingUID("modbus:serial:bus");
        var bridge = BridgeBuilder
                .create(new ThingTypeUID("modbus", "serial"), port).withConfiguration(new Configuration(Map.of("port",
                        "test-bus", "baud", 9600, "dataBits", 8, "stopBits", "1.0", "parity", "none", "id", 3)))
                .build();
        var manager = mock(ModbusManager.class);
        var transport = mock(ModbusCommunicationInterface.class);
        when(manager.newModbusCommunicationInterface(any(), any())).thenReturn(transport);
        when(transport.registerRegularPoll(any(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(i -> mock(PollTask.class));
        when(transport.submitOneTimeWrite(any(), any(), any())).thenAnswer(i -> new CompletableFuture<>());
        var callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(port)).thenReturn(bridge);
        when(callback.isChannelLinked(any())).thenReturn(true);
        doAnswer(i -> {
            i.<Thing> getArgument(0).setStatusInfo(i.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());

        var parent = new ModbusSerialThingHandler(bridge, manager);
        bridge.setHandler(parent);
        parent.setCallback(callback);
        var first = device(port, "first", Map.of());
        var second = device(port, "second", Map.of("slave", 7));
        try {
            parent.initialize();
            assertEquals(ThingStatus.ONLINE, bridge.getStatus());
            for (var child : new GenericDeviceHandler[] { first, second }) {
                child.setCallback(callback);
                child.initialize();
                child.handleCommand(new ChannelUID(child.getThing().getUID(), "speed"), new DecimalType(50));
            }
            var ordered = inOrder(transport);
            for (int unit : new int[] { 3, 7 }) {
                ordered.verify(transport).registerRegularPoll(
                        argThat(r -> r.getUnitID() == unit && r.getReference() == 100), anyLong(), anyLong(), any(),
                        any());
                ordered.verify(transport).submitOneTimeWrite(argThat(w -> w.getUnitID() == unit), any(), any());
            }
        } finally {
            second.dispose();
            first.dispose();
            parent.dispose();
        }
    }

    private GenericDeviceHandler device(ThingUID port, String name, Map<String, Object> config) {
        var uid = new ThingUID("modbus:generic:bus:" + name);
        var channel = ChannelBuilder.create(new ChannelUID(uid, "speed"), "Number")
                .withType(new ChannelTypeUID("modbus", "number"))
                .withConfiguration(new Configuration(Map.of("address", 100, "write", "always"))).build();
        var thing = ThingBuilder.create(GenericBindingConstants.THING_TYPE_GENERIC, uid).withBridge(port)
                .withConfiguration(new Configuration(config)).withChannels(channel).build();
        return new GenericDeviceHandler(thing, new GenericStateDescriptionProvider());
    }
}
