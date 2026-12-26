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

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.core.library.items.ImageItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.type.ChannelTypeRegistry;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public class MoonrakerOSGiTest extends MoonrakerOSGiSupport {
    @Test
    public void suggestsPrinterUnitsWhenCreatingItems() {
        var registry = getService(ChannelTypeRegistry.class);
        assertNotNull(registry);
        Map.ofEntries(Map.entry("print-filamentUsed", "mm"), Map.entry("print-filamentRemaining", "mm"),
                Map.entry("file-filamentTotal", "mm"), Map.entry("file-filamentWeight", "g"),
                Map.entry("file-layerHeight", "mm"), Map.entry("file-firstLayerHeight", "mm"),
                Map.entry("file-objectHeight", "mm"), Map.entry("file-nozzleDiameter", "mm"),
                Map.entry("toolhead-positionX", "mm"), Map.entry("toolhead-positionY", "mm"),
                Map.entry("toolhead-positionZ", "mm"), Map.entry("toolhead-speed", "mm/s"), Map.entry("fan-rpm", "rpm"),
                Map.entry("job-progress", "%"), Map.entry("prusa-fan-speed", "rpm")).forEach((id, hint) -> {
                    var type = registry.getChannelType(new ChannelTypeUID("threedprinter", id));
                    assertNotNull(type, id);
                    assertEquals(hint, type.getUnitHint(), id);
                });
        assertNotNull(new QuantityType<>("1 mm/s").toUnit("m/s"));
    }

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
    public void discoversAnEnabledSnapshotAndPublishesItWithoutForwardingCredentials() throws Exception {
        var fake = start(Authentication.API_KEY, Map.of("apiKey", "printer-key"));
        online(fake);
        assertTrue(fake.requests().stream().noneMatch(r -> "/server/webcams/list".equals(r.path())));
        var snapshot = link(new ImageItem("DiscoveredCamera"), "camera-snapshot");
        waitForAssert(
                () -> assertEquals("image/png", assertInstanceOf(RawType.class, snapshot.getState()).getMimeType()));

        assertTrue(fake.requests().stream()
                .anyMatch(r -> "/server/webcams/list".equals(r.path()) && "printer-key".equals(r.apiKey())));
        assertTrue(fake.requests().stream().anyMatch(r -> "/camera/discovered.png".equals(r.path())
                && "action=snapshot".equals(r.query()) && r.apiKey() == null && r.bearer() == null));
        assertTrue(fake.requests().stream().noneMatch(r -> "/camera/disabled.png".equals(r.path())));
    }

    @Test
    public void honorsMillisecondIntervalWhilePrinterSynchronizationIsBlocked() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of("cameraRefreshInterval", BigDecimal.valueOf(500)));
        online(fake);
        var image = link(new ImageItem("IndependentCamera"), "camera-snapshot");
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));

        var printerPoll = fake.delayNextQuery();
        try {
            assertTrue(printerPoll.captured().await(5, TimeUnit.SECONDS));
            var cameraPoll = fake.delayNextSnapshot();
            try {
                assertTrue(cameraPoll.captured().await(4, TimeUnit.SECONDS));
                var followingPoll = fake.delayNextSnapshot();
                try {
                    long previousCompletion = System.nanoTime();
                    cameraPoll.release().countDown();
                    assertTrue(followingPoll.captured().await(3, TimeUnit.SECONDS));
                    assertTrue(System.nanoTime() - previousCompletion >= TimeUnit.MILLISECONDS.toNanos(500));
                } finally {
                    followingPoll.release().countDown();
                }
            } finally {
                cameraPoll.release().countDown();
            }
        } finally {
            printerPoll.release().countDown();
        }
    }

    @Test
    public void disablesSnapshotsAndDiscardsAnInFlightImage() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var image = link(new ImageItem("SwitchedCamera"), "camera-snapshot");
        var enabled = link(new SwitchItem("CameraEnabled"), "camera-enabled");
        state(enabled, "ON");
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));

        var inFlight = fake.delayNextSnapshot();
        try {
            command(image, RefreshType.REFRESH);
            assertTrue(inFlight.captured().await(5, TimeUnit.SECONDS));
            command(enabled, OnOffType.OFF);
            state(image, UnDefType.UNDEF.toString());
            state(enabled, "OFF");
            waitForAssert(() -> assertEquals("false", thing().getProperties().get("cameraEnabled")));
        } finally {
            inFlight.release().countDown();
        }

        var next = fake.delayNextSnapshot();
        try {
            things().updateConfiguration(UID, Map.of("cameraRefreshInterval", BigDecimal.valueOf(500)));
            online(fake);
            state(enabled, "OFF");
            command(image, RefreshType.REFRESH);
            assertFalse(next.captured().await(2, TimeUnit.SECONDS));
            state(image, UnDefType.UNDEF.toString());

            command(enabled, OnOffType.ON);
            state(enabled, "ON");
            assertTrue(next.captured().await(5, TimeUnit.SECONDS));
        } finally {
            next.release().countDown();
        }
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));
        waitForAssert(() -> assertEquals("true", thing().getProperties().get("cameraEnabled")));
    }

    @Test
    public void republishesCameraSwitchStateWhenTheItemLosesItsValue() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var enabled = link(new SwitchItem("CameraSwitchWithLostState"), "camera-enabled");
        var uid = new ChannelUID(UID, "camera-enabled");
        var handler = Objects.requireNonNull(thing().getHandler());
        state(enabled, "ON");

        enabled.setState(UnDefType.NULL);
        handler.handleCommand(uid, OnOffType.ON);
        state(enabled, "ON");

        handler.handleCommand(uid, OnOffType.OFF);
        state(enabled, "OFF");
        assertEquals("false", thing().getProperties().get("cameraEnabled"));

        enabled.setState(UnDefType.NULL);
        handler.handleCommand(uid, OnOffType.OFF);
        state(enabled, "OFF");
    }

    @Test
    public void wakesSnapmakerCameraOnEnableAndWaitsForFreshFrame() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of(), FakeMoonrakerServer::advertiseSnapmakerCamera);
        online(fake);
        var enabled = link(new SwitchItem("SnapmakerCameraEnabled"), "camera-enabled");
        command(enabled, OnOffType.OFF);
        state(enabled, "OFF");
        var image = link(new ImageItem("SnapmakerCameraImage"), "camera-snapshot");
        command(image, RefreshType.REFRESH);
        assertEquals(0, fake.cameraWakeCount());

        command(enabled, OnOffType.ON);
        waitForAssert(() -> assertEquals(1, fake.cameraWakeCount()));
        waitForAssert(() -> assertTrue(fake.requests().stream() //
                .filter(request -> "/server/files/camera/monitor.jpg".equals(request.path())) //
                .count() >= 2));
        state(image, UnDefType.UNDEF.toString());
        assertEquals(1, fake.cameraWakeCount());
        fake.cameraFrameFresh(true);
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));

        command(enabled, OnOffType.OFF);
        state(image, UnDefType.UNDEF.toString());
        fake.cameraFrameFresh(false);
        command(enabled, OnOffType.ON);
        waitForAssert(() -> assertEquals(2, fake.cameraWakeCount()));
        fake.cameraFrameFresh(true);
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));
    }

    @Test
    public void authenticatesMoonrakerFileSnapshotsBehindAProxy() throws Exception {
        var fake = start(Authentication.API_KEY, Map.of("apiKey", "printer-key"));
        online(fake);
        String path = "/server/files/camera/protected.png";
        things().updateConfiguration(UID, Map.of("cameraSnapshotUrl", fake.url() + path));
        var image = link(new ImageItem("ProtectedCamera"), "camera-snapshot");
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));
        waitForAssert(() -> assertTrue(fake.requests().stream() //
                .anyMatch(request -> path.equals(request.path()) && "printer-key".equals(request.apiKey()))));
    }

    @Test
    public void renewsJwtForDiscoveredMoonrakerFiles() throws Exception {
        var fake = start(Authentication.JWT, Map.of("jwt", "access-1", "refreshToken", "refresh-token"),
                FakeMoonrakerServer::advertiseSnapmakerCamera);
        online(fake);
        fake.cameraFrameFresh(true);
        var image = link(new ImageItem("JwtCamera"), "camera-snapshot");
        waitForAssert(() -> assertInstanceOf(RawType.class, image.getState()));
        fake.expireToken(true);
        command(image, RefreshType.REFRESH);
        waitForAssert(() -> assertTrue(fake.requests().stream() //
                .anyMatch(request -> "/server/files/camera/monitor.jpg".equals(request.path())
                        && "Bearer access-2".equals(request.bearer()))));
    }

    @Test
    public void usesTheManualSnapshotUrlWithoutQueryingMoonrakerWebcams() throws Exception {
        try (var camera = new FakeMoonrakerServer(Authentication.TRUSTED)) {
            var fake = start(Authentication.API_KEY,
                    Map.of("apiKey", "printer-key", "cameraSnapshotUrl", camera.url() + "/camera/manual.png"));
            online(fake);
            var snapshot = link(new ImageItem("ManualCamera"), "camera-snapshot");
            waitForAssert(() -> assertEquals("image/png",
                    assertInstanceOf(RawType.class, snapshot.getState()).getMimeType()));

            assertTrue(fake.requests().stream().noneMatch(r -> "/server/webcams/list".equals(r.path())));
            assertEquals(0, fake.cameraWakeCount());
            assertTrue(camera.requests().stream()
                    .anyMatch(r -> "/camera/manual.png".equals(r.path()) && r.apiKey() == null && r.bearer() == null));
        }
    }

    @Test
    public void leavesThePrinterOnlineWhenTheSnapshotUrlDoesNotReturnAnImage() throws Exception {
        try (var camera = new FakeMoonrakerServer(Authentication.TRUSTED)) {
            var fake = start(Authentication.TRUSTED, Map.of("cameraSnapshotUrl", camera.url() + "/camera/page"));
            online(fake);
            var snapshot = link(new ImageItem("UnavailableCamera"), "camera-snapshot");
            state(snapshot, UnDefType.UNDEF.toString());

            assertTrue(camera.requests().stream().anyMatch(r -> "/camera/page".equals(r.path())));
            assertEquals(org.openhab.core.thing.ThingStatus.ONLINE, thing().getStatus());
        }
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
