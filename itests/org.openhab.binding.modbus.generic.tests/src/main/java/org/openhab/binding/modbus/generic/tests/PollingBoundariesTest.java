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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.DecimalType;

/**
 * Grouping around a command register with linked Items and a TCP peer that only accepts single-register reads.
 *
 * @author Sami Salonen - Integration tests
 */
@NonNullByDefault
public class PollingBoundariesTest extends GenericWireFixture {
    @Test
    public void readBothSidesOfACommandRegisterIndependently() throws Exception {
        registers.put(10, 52);
        registers.put(12, 73);
        load("""
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:tcp:generic-test
                    config: { scanInterval: 5, maxGap: 1 }
                    channels:
                      speed:
                        itemType: Number
                        config: { address: 10, block: motor }
                      demand:
                        itemType: Number
                        config: { address: 11, write: only, min: 0, max: 100 }
                      load:
                        itemType: Number
                        config: { address: 12, block: drive }
                items:
                  FanSpeed:
                    type: Number
                    channel: modbus:generic:generic-test:device:speed
                  FanDemand:
                    type: Number
                    channel: modbus:generic:generic-test:device:demand
                  FanLoad:
                    type: Number
                    channel: modbus:generic:generic-test:device:load
                """);
        waitForAssert(() -> {
            assertEquals(new DecimalType(52), requireNonNull(items.get("FanSpeed")).getState());
            assertEquals(new DecimalType(73), requireNonNull(items.get("FanLoad")).getState());
        });
        events.post(ItemEventFactory.createCommandEvent("FanDemand", new DecimalType(60)));
        expectWrite("06000b003c");
    }
}
