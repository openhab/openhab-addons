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
package org.openhab.binding.moonraker.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.moonraker.test.server.FakePrinter.json;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.moonraker.test.server.FakeMoonrakerServer;
import org.openhab.binding.moonraker.test.server.FakeMoonrakerServer.Authentication;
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
        assertEquals(ThingStatus.ONLINE, thing().getStatus());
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
        } finally {
            delay.release().countDown();
        }
        waitForAssert(() -> assertEquals("New notification", message.getState().toString()), 10000, 50);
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
