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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.UnDefType;

/**
 * Exchange RTU frames with the two simulated units on a private pseudo-terminal.
 *
 * @author Sami Salonen - Initial contribution
 */
@NonNullByDefault
public class VirtualSerialTest extends GenericWireFixture {
    private static final String SERIAL_PORTS = "gnu.io.rxtx.SerialPorts";
    private @Nullable String previousPorts;
    private @NonNullByDefault({}) VirtualRtuBus bus;

    @Override
    protected void setUpBridge() {
        bus = new VirtualRtuBus();
        previousPorts = System.setProperty(SERIAL_PORTS, bus.port());
        addSerialBridge("generic-test", 3);
    }

    private void addSerialBridge(String name, int unit) {
        addBridge("serial", new ThingUID("modbus:serial:" + name), Map.of("port", bus.port(), "baud", 9600, "dataBits",
                8, "stopBits", "1.0", "parity", "none", "encoding", "rtu", "id", unit, "receiveTimeoutMillis", 150));
    }

    @Override
    @AfterEach
    public void tearDown() throws Exception {
        try {
            super.tearDown();
        } finally {
            if (bus != null) {
                String previous = previousPorts;
                if (previous == null) {
                    System.clearProperty(SERIAL_PORTS);
                } else {
                    System.setProperty(SERIAL_PORTS, previous);
                }
                bus.close();
            }
        }
    }

    @Test
    public void routesReadsAndWritesToInheritedAndOverriddenUnits() throws Exception {
        loadFans("generic-test", "slave: 7,");
        checkWrites();
    }

    @Test
    public void inheritsDifferentIdsFromTwoBridgesOnOneSerialPort() throws Exception {
        addSerialBridge("second-bridge", 7);
        loadFans("second-bridge", "");
        checkWrites();
    }

    @Test
    public void silentUnitRecoversWithoutInterruptingItsSibling() throws Exception {
        loadFans("generic-test", "slave: 7,");
        ThingUID second = new ThingUID("modbus:generic:generic-test:second");
        bus.silenceSecondUnit();
        expectOutage(second, 25);
        command("FirstFanSpeed", 32);
        bus.expectWrite(3, 32);
        expectOutage(second, 32);
        bus.restoreSecondUnit(55);
        expectSpeeds(32, 55);
        waitForAssert(() -> assertEquals(ThingStatus.ONLINE, requireNonNull(things.get(second)).getStatus()));
        command("SecondFanSpeed", 65);
        bus.expectWrite(7, 65);
        expectSpeeds(32, 65);
    }

    private void expectOutage(ThingUID second, int firstSpeed) {
        waitForAssert(() -> {
            assertEquals(ThingStatus.OFFLINE, requireNonNull(things.get(second)).getStatus());
            assertEquals(UnDefType.UNDEF, requireNonNull(items.get("SecondFanSpeed")).getState());
            assertEquals(ThingStatus.ONLINE, requireNonNull(things.get(DEVICE)).getStatus());
            assertEquals(new DecimalType(firstSpeed), requireNonNull(items.get("FirstFanSpeed")).getState());
        });
    }

    private void loadFans(String secondBridge, String override) throws Exception {
        load("""
                version: 1
                things:
                  modbus:generic:generic-test:device:
                    bridge: modbus:serial:generic-test
                    config: { scanInterval: 0.25 }
                    channels:
                      speed:
                        itemType: Number
                        config: { address: 100, write: always, min: 0, max: 100 }
                  modbus:generic:%1$s:second:
                    bridge: modbus:serial:%1$s
                    config: { %2$s scanInterval: 0.25, maxTries: 1 }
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
                """.formatted(secondBridge, override));
        expectSpeeds(25, 50);
    }

    private void command(String item, int value) {
        events.post(ItemEventFactory.createCommandEvent(item, new DecimalType(value)));
    }

    private void checkWrites() throws InterruptedException {
        command("SecondFanSpeed", 60);
        bus.expectWrite(7, 60);
        expectSpeeds(25, 60);
        command("FirstFanSpeed", 30);
        bus.expectWrite(3, 30);
        expectSpeeds(30, 60);
    }

    private void expectSpeeds(int first, int second) {
        waitForAssert(() -> {
            assertEquals(new DecimalType(first), requireNonNull(items.get("FirstFanSpeed")).getState());
            assertEquals(new DecimalType(second), requireNonNull(items.get("SecondFanSpeed")).getState());
        });
    }
}
