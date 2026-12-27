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

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer;
import org.openhab.binding.threedprinter.test.server.FakeMoonrakerServer.Authentication;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.thing.ThingStatus;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public class MoonrakerRecoveryOSGiTest extends MoonrakerOSGiSupport {
    @Test
    public void fallsBackToRestThenReconnectsAndRediscoversAfterKlipperRestart() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var message = link(new StringItem("ReconnectMessage"), "printer#displayMessage");
        var socket = link(new SwitchItem("MoonrakerWebSocket"), "server#webSocketConnected");
        var ready = link(new SwitchItem("MoonrakerReady"), "printer#ready");
        state(socket, "ON");
        fake.webSocketsAvailable(false);
        state(socket, "OFF");
        fake.updateWithoutNotification(json("{\"display_status\":{\"message\":\"REST fallback\"}}"));
        state(message, "REST fallback");
        fake.webSocketsAvailable(true);
        state(socket, "ON");

        int subscriptions = fake.subscriptionCount();
        fake.klippy("disconnected");
        state(ready, "OFF");
        waitForAssert(() -> assertEquals(ThingStatus.OFFLINE, thing().getStatus()));
        fake.printer().remove("extruder1");
        fake.klippy("ready");
        state(ready, "ON");
        waitForAssert(() -> {
            assertNull(thing().getChannel("extruder1#temperature"));
            assertTrue(fake.subscriptionCount() > subscriptions);
        }, 10000, 50);
    }

    @Test
    public void recoversFromOutageAndRejectsLateRestData() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var message = link(new StringItem("PrinterQueueMessage"), "printer#displayMessage");
        var delay = fake.delayNextQuery();
        actions().refresh();
        try {
            assertTrue(delay.captured().await(8, TimeUnit.SECONDS));
            fake.publish(json("{\"display_status\":{\"message\":\"New notification\"}}"));
            state(message, "New notification");
            var nextPoll = fake.delayNextQuery();
            actions().refresh();
            delay.release().countDown();
            try {
                assertTrue(nextPoll.captured().await(8, TimeUnit.SECONDS));
                assertEquals("New notification", message.getState().toString());
            } finally {
                nextPoll.release().countDown();
            }
        } finally {
            delay.release().countDown();
        }
        fake.available(false);
        actions().refresh();
        waitForAssert(() -> assertEquals(ThingStatus.OFFLINE, thing().getStatus()), 10000, 50);
        int prior = fake.subscriptionCount();
        fake.available(true);
        waitForAssert(() -> {
            assertEquals(ThingStatus.ONLINE, thing().getStatus());
            assertTrue(fake.subscriptionCount() > prior);
        }, 15000, 50);
    }

    @Test
    public void ignoresPollFailureFromEarlierPrinterEpoch() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        var ready = link(new SwitchItem("PrinterReadyAfterFailedPoll"), "printer#ready");
        state(ready, "ON");
        var oldPoll = fake.delayNextFailedQuery();
        actions().refresh();
        try {
            assertTrue(oldPoll.captured().await(8, TimeUnit.SECONDS));
            fake.klippy("shutdown");
            state(ready, "OFF");
            var shutdownStatus = thing().getStatusInfo();
            assertEquals(ThingStatus.OFFLINE, shutdownStatus.getStatus());
            fake.printer().klippy("ready");
            var nextPoll = fake.delayNextQuery();
            oldPoll.release().countDown();
            try {
                assertTrue(nextPoll.captured().await(8, TimeUnit.SECONDS));
                assertEquals(shutdownStatus, thing().getStatusInfo());
            } finally {
                nextPoll.release().countDown();
            }
            state(ready, "ON");
            waitForAssert(() -> assertEquals(ThingStatus.ONLINE, thing().getStatus()));
        } finally {
            oldPoll.release().countDown();
        }
    }

    @Test
    public void recoversFromSilentHostRebootAndRemovesObsoleteMcuProperties() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of(), simulator -> simulator.updateWithoutNotification(json("""
                {"mcu expansion":{"mcu_version":"extra","mcu_build_versions":"compiler"}}
                """)));
        online(fake);
        waitForAssert(() -> assertEquals("extra", thing().getProperties().get("mcu.expansion.version")), 10000, 50);
        var print = link(new StringItem("RebootPrintState"), "print#state");
        var socket = link(new SwitchItem("RebootWebSocket"), "server#webSocketConnected");
        fake.publish(fake.printer().job("printing", "old.gcode", 0.4, 90));
        state(print, "printing");
        state(socket, "ON");

        fake.printer().reboot();
        fake.webSocketsAvailable(false);
        state(socket, "OFF");
        actions().refresh();
        state(print, "standby");
        assertFalse(thing().getProperties().containsKey("mcu.expansion.version"));
        assertFalse(thing().getProperties().containsKey("mcu.expansion.build"));
        assertNotNull(thing().getProperties().get("mcu.version"));
        fake.webSocketsAvailable(true);
        state(socket, "ON");
    }

    @Test
    public void fetchesLargeSettingsOutOfBandAndRetriesMetadataAfterNotFound() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of(),
                simulator -> simulator.updateWithoutNotification(
                        json("{\"configfile\":{\"settings\":{\"gcode_macro long\":{\"gcode\":\"" + "x".repeat(75_000)
                                + "\"},\"printer\":{}}}}")));
        online(fake);
        var socket = link(new SwitchItem("LargeSettingsWebSocket"), "server#webSocketConnected");
        state(socket, "ON");
        assertTrue(fake.requests().stream()
                .anyMatch(r -> "/printer/objects/query".equals(r.path()) && "configfile=settings".equals(r.query())));

        var slicer = link(new StringItem("LateSlicerMetadata"), "file#slicer");
        fake.notFoundNext("/server/files/metadata");
        fake.publish(fake.printer().job("printing", "late-metadata.gcode", 0.1, 15));
        state(slicer, "PrusaSlicer");
        assertEquals(2, fake.requests().stream().filter(r -> "/server/files/metadata".equals(r.path())).count());
    }

    @Test
    public void closesOldConnectionsOnConfigurationChangeAndRemoval() throws Exception {
        var first = start(Authentication.TRUSTED, Map.of());
        online(first);
        try (var replacement = new FakeMoonrakerServer(Authentication.TRUSTED)) {
            things().updateConfiguration(UID, Map.of("url", replacement.url().toString()));
            online(replacement);
            waitForAssert(() -> assertEquals(0, first.socketCount()), 10000, 50);
            removeThing();
            waitForAssert(() -> assertEquals(0, replacement.socketCount()), 10000, 50);
        }
    }

    @Test
    public void handlesMalformedAndFailedResponses() throws Exception {
        var fake = start(Authentication.TRUSTED, Map.of());
        online(fake);
        fake.available(false);
        actions().refresh();
        waitForAssert(() -> assertEquals(ThingStatus.OFFLINE, thing().getStatus()), 10000, 50);
        fake.malformNext("/server/info");
        fake.failNext("/machine/proc_stats");
        fake.available(true);
        int initial = fake.subscriptionCount();
        waitForAssert(() -> {
            assertEquals(ThingStatus.ONLINE, thing().getStatus());
            assertTrue(fake.subscriptionCount() > initial);
        }, 15000, 50);
    }
}
