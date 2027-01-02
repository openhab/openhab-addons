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
package org.openhab.binding.modbus.generic.tests;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.service.WatchService;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.RefreshType;

/**
 * Check native YAML declarations through linked Items, including a live configuration edit.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
public class ChannelYamlTest extends GenericWireFixture {
    private String dimensioned(String dimension) {
        return """
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    channels:
                      power:
                        itemType: Number
                        itemDimension: %s
                        config: { address: 100, dataType: int16, unit: kW }
                """.formatted(dimension);
    }

    @Test
    public void assignsGenericTypeAndPreservesDimension() throws IOException {
        applyYaml(WatchService.Kind.CREATE, dimensioned("Power"));
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            var device = requireNonNull(things.get(DEVICE));
            assertEquals(ThingStatus.ONLINE, device.getStatus());
            assertEquals(ENDPOINT, device.getBridgeUID());
            assertNotNull(device.getHandler());
            assertNotNull(device.getChannel("power"));
            var channel = requireNonNull(device.getChannel("power"));
            assertNotNull(channel.getChannelTypeUID());
            assertEquals("Number:Power", channel.getAcceptedItemType());
            assertEquals("modbus:number", requireNonNull(channel.getChannelTypeUID()).toString());
        });
    }

    @Test
    public void rejectsIncompatibleDimension() throws IOException {
        applyYaml(WatchService.Kind.CREATE, dimensioned("Energy"));
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            var device = requireNonNull(things.get(DEVICE));
            assertNotNull(device.getHandler());
            assertEquals(ThingStatus.OFFLINE, device.getStatus());
            assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, device.getStatusInfo().getStatusDetail());
            assertTrue(String.valueOf(device.getStatusInfo().getDescription()).contains("power"));
        });
    }

    @Test
    public void distinguishesPercentageQuantitiesAndControlsInNativeYaml() throws Exception {
        registers.put(100, 50);
        applyYaml(WatchService.Kind.CREATE, """
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    config: { scanInterval: 0.125 }
                    channels:
                      soc:
                        itemType: Number
                        itemDimension: Dimensionless
                        config: { address: 100, unit: "%" }
                      light:
                        itemType: Dimmer
                        config: { address: 100 }
                      shade:
                        itemType: Rollershutter
                        config: { address: 100 }
                items:
                  GenericBattery:
                    type: Number
                    dimension: Dimensionless
                    unit: "%"
                    channel: modbus:generic:generic-test:device:soc
                  GenericLamp:
                    type: Dimmer
                    channel: modbus:generic:generic-test:device:light
                  GenericBlind:
                    type: Rollershutter
                    channel: modbus:generic:generic-test:device:shade
                """);
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            var device = requireNonNull(things.get(DEVICE));
            assertEquals(ThingStatus.ONLINE, device.getStatus());
            assertEquals("Number:Dimensionless", requireNonNull(device.getChannel("soc")).getAcceptedItemType());
            assertEquals("Dimmer", requireNonNull(device.getChannel("light")).getAcceptedItemType());
            assertEquals("Rollershutter", requireNonNull(device.getChannel("shade")).getAcceptedItemType());
            var charge = assertInstanceOf(QuantityType.class, requireNonNull(items.get("GenericBattery")).getState());
            assertEquals(QuantityType.valueOf("50 %"), charge);
            for (String id : Set.of("GenericLamp", "GenericBlind")) {
                assertEquals(new PercentType(50),
                        assertInstanceOf(PercentType.class, requireNonNull(items.get(id)).getState()));
            }
        });
    }

    @Test
    public void linkedKilowattCommandUsesDeviceWattsBeforeInverseScaling() throws Exception {
        registers.put(100, 9900);
        applyYaml(WatchService.Kind.CREATE, """
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    channels:
                      power:
                        itemType: Number
                        itemDimension: Power
                        config: { address: 100, unit: W, scale: 0.1, offset: 10, write: always, scanInterval: 0.125 }
                items:
                  GenericYamlValue:
                    type: Number
                    dimension: Power
                    unit: kW
                    channel: modbus:generic:generic-test:device:power
                """);
        waitForAssert(() -> {
            assertEquals(QuantityType.valueOf("1 kW"), requireNonNull(items.get(ITEM)).getState());
        });
        events.post(ItemEventFactory.createCommandEvent(ITEM, QuantityType.valueOf("1.2 kW")));
        expectWrite("0600642e7c");
    }

    private String route(String channel, int address) {
        return """
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    config: { scanInterval: 0, maxTries: 1 }
                    channels:
                      %s:
                        type: number
                        config:
                          inputType: holding
                          address: %d
                          dataType: int16
                          scale: 0.1
                          write: always
                items:
                  GenericYamlValue:
                    type: Number
                    channel: modbus:generic:generic-test:device:%s
                """.formatted(channel, address, channel);
    }

    @Test
    public void reloadReplacesItemReadAndCommandRoutes() throws Exception {
        applyYaml(WatchService.Kind.CREATE, route("original", 100));
        checkRoute("original", 100, "12.3", 123);
        applyYaml(WatchService.Kind.MODIFY, route("replacement", 101));
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            assertNull(requireNonNull(things.get(DEVICE)).getChannel("original"));
            assertTrue(links.getLinks(new ChannelUID(DEVICE, "original")).isEmpty());
        });
        checkRoute("replacement", 101, "45.6", 456);
    }

    private void checkRoute(String channel, int address, String command, int raw) throws Exception {
        waitForAssert(() -> {
            assertNotNull(things.get(DEVICE));
            var device = requireNonNull(things.get(DEVICE));
            assertEquals(ThingStatus.ONLINE, device.getStatus());
            assertNotNull(device.getChannel(channel));
            assertNotNull(items.get(ITEM));
            assertEquals(Set.of(new ChannelUID(DEVICE, channel)), links.getBoundChannels(ITEM));
        });
        // Only a new read of this address can supply the changed value.
        int value = address == 100 ? 417 : 892;
        registers.put(address, value);
        events.post(ItemEventFactory.createCommandEvent(ITEM, RefreshType.REFRESH));
        waitForAssert(() -> {
            var state = assertInstanceOf(DecimalType.class, requireNonNull(items.get(ITEM)).getState());
            assertEquals(0, BigDecimal.valueOf(value, 1).compareTo(state.toBigDecimal()));
        });
        events.post(ItemEventFactory.createCommandEvent(ITEM, new DecimalType(command)));
        expectWrite("06%04x%04x".formatted(address, raw));
    }
}
