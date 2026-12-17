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
package org.openhab.binding.threedprinter.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.threedprinter.test.server.FakePrinter.json;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.core.library.items.ImageItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.RawType;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public class MoonrakerOSGiTest extends MoonrakerOSGiSupport {
    @Test
    public void discoversChannelsAndPublishesACompletePrintLifecycle() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of(), server -> server.updateWithoutNotification(json("""
                {"extruder2":{"temperature":26,"target":0},"extruder3":{"temperature":28,"target":0}}
                """)));
        online(fake);
        assertNotNull(thing().getChannel("file#size"));
        assertNotNull(thing().getChannel("extruder1#temperature"));
        assertNotNull(thing().getChannel("nozzle-temperature-2"));
        assertNotNull(thing().getChannel("nozzle-temperature-3"));
        assertNotNull(thing().getChannel("nozzle-temperature-4"));
        assertNotNull(thing().getChannel("extruder3#temperature"));
        assertNotNull(thing().getChannel("bed#targetTemperature"));
        Map.of("extruder#heating", "Extruder 0 Heating", "extruder1#heating", "Extruder 1 Heating", "extruder2#heating",
                "Extruder 2 Heating", "extruder3#heating", "Extruder 3 Heating", "bed#heating", "Bed Heating",
                "heater-chamber#heating", "Heater chamber Heating", "heater-chamber#temperature",
                "Heater chamber Temperature").forEach((id, label) -> {
                    var channel = thing().getChannel(id);
                    assertNotNull(channel, id);
                    assertEquals(label, channel.getLabel(), id);
                });
        assertNotNull(thing().getChannel("temperature-enclosure#measuredMinTemp"));
        assertNotNull(thing().getChannel("filament-runout#detected"));
        assertEquals("fake-klipper", thing().getProperties().get("hostname"));
        var printState = link(new StringItem("MoonrakerPrintState"), "print#state");
        var legacyState = link(new StringItem("KlipperLegacyState"), "printer-state");
        var preview = link(new ImageItem("KlipperPreview"), "job-preview");
        var printing = link(new SwitchItem("MoonrakerPrinting"), "print#printing");
        var remaining = link(numberItem("Number:Time", "MoonrakerRemaining"), "print#remainingTime");
        var slicer = link(new StringItem("MoonrakerSlicer"), "file#slicer");
        var firstExtruder = link(numberItem("Number:Temperature", "FirstNozzle"), "extruder#temperature");
        var otherExtruder = link(numberItem("Number:Temperature", "OtherNozzle"), "extruder1#temperature");
        actions().startPrint("models/test cube.gcode");
        state(printState, "printing");
        state(legacyState, "PRINTING");
        waitForAssert(
                () -> assertEquals("image/png", assertInstanceOf(RawType.class, preview.getState()).getMimeType()));
        state(printing, "ON");
        state(slicer, "PrusaSlicer");
        fake.publish(fake.printer().job("printing", "models/test cube.gcode", 0.25, 1800));
        waitForAssert(() -> assertEquals(5400.0, quantityValue(remaining, "s"), 0.001), 10000, 50);

        fake.publish(json("{\"extruder\":{\"temperature\":190},\"extruder1\":{\"temperature\":205}}"));
        waitForAssert(() -> {
            assertEquals(190.0, quantityValue(firstExtruder, "°C"), 0.001);
            assertEquals(205.0, quantityValue(otherExtruder, "°C"), 0.001);
        }, 10000, 50);
        actions().pausePrint();
        state(printState, "paused");
        state(printing, "OFF");
        actions().resumePrint();
        state(printState, "printing");
        fake.publish(fake.printer().job("complete", "models/test cube.gcode", 1, 2000));
        state(printState, "complete");
        waitForAssert(() -> assertEquals(0.0, quantityValue(remaining, "s"), 0.001), 10000, 50);
    }

    @Test
    public void simulatorSelectsRequestedObjectsAndAvailableFields() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var connection = fake.url()
                .resolve("/proxy/printer/objects/query"
                        + "?heater_generic%20chamber=target,unavailable&temperature_sensor%20absent=temperature")
                .toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try (var body = connection.getInputStream()) {
            var status = json(new String(body.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject("result")
                    .getAsJsonObject("status");
            assertEquals(java.util.Set.of("heater_generic chamber"), status.keySet());
            assertEquals(java.util.Set.of("target"), status.getAsJsonObject("heater_generic chamber").keySet());
        }
    }
}
