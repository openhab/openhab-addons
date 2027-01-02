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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.ThingUID;

/**
 * Two units on one TCP gateway may use identical register maps.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
public class SharedGatewayTest extends GenericWireFixture {
    private final Map<Integer, Integer> secondUnit = new ConcurrentHashMap<>();

    @Override
    protected Map<Integer, Integer> registersFor(int unit) {
        return unit == 7 ? secondUnit : super.registersFor(unit);
    }

    @Test
    public void inheritsOrOverridesTheBridgeUnitForReadsAndWrites() throws Exception {
        checkRouting("generic-test", "slave: 7");
    }

    @Test
    public void inheritsDifferentIdsFromTwoBridgesOnTheSameEndpoint() throws Exception {
        addTcpBridge(new ThingUID("modbus:tcp:second-bridge"), 7);
        checkRouting("second-bridge", "");
    }

    private void checkRouting(String bridge, String configuration) throws Exception {
        registers.put(100, 25);
        secondUnit.put(100, 50);
        load("""
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    channels:
                      speed:
                        itemType: Number
                        config: { address: 100, write: always, min: 0, max: 100 }
                  modbus:generic:%1$s:second:
                    bridge: modbus:tcp:%1$s
                    config: { %2$s }
                    channels:
                      speed:
                        itemType: Number
                        config: { address: 100, write: always, min: 0, max: 100 }
                items:
                  FirstFanSpeed:
                    type: Number
                    channel: modbus:generic:generic-test:device:speed
                  SecondFanSpeed:
                    type: Number
                    channel: modbus:generic:%1$s:second:speed
                """.formatted(bridge, configuration));
        waitForAssert(() -> {
            assertEquals(new DecimalType(25), requireNonNull(items.get("FirstFanSpeed")).getState());
            assertEquals(new DecimalType(50), requireNonNull(items.get("SecondFanSpeed")).getState());
        });
        events.post(ItemEventFactory.createCommandEvent("SecondFanSpeed", new DecimalType(60)));
        expectWrite("060064003c");
        assertEquals(25, registers.get(100));
        assertEquals(60, secondUnit.get(100));
        events.post(ItemEventFactory.createCommandEvent("FirstFanSpeed", new DecimalType(30)));
        expectWrite("060064001e");
        assertEquals(30, registers.get(100));
        assertEquals(60, secondUnit.get(100));
    }
}
