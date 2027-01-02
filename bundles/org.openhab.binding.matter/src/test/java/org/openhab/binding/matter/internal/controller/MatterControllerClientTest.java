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
package org.openhab.binding.matter.internal.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Test class for the connection parameters that {@link MatterControllerClient} passes to the Matter server.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
class MatterControllerClientTest {

    private static final Map<String, String> BASE = Map.of("nodeId", "1", "controllerName", "controller", "storagePath",
            "/data");

    private static Map<String, String> parameters(boolean bluetooth, String wifiSsid, String wifiPassword) {
        return MatterControllerClient.connectionParameters(BigInteger.ONE, "controller", "/data", bluetooth, wifiSsid,
                wifiPassword);
    }

    @Test
    void testDefaultsPassNeitherBluetoothNorWifi() {
        assertEquals(BASE, parameters(false, "", ""));
    }

    @Test
    void testBluetoothIsOnlyPassedWhenEnabled() {
        assertEquals(Map.of("nodeId", "1", "controllerName", "controller", "storagePath", "/data", "bluetooth", "true"),
                parameters(true, "", ""));
    }

    @Test
    void testWifiNetworkIsPassedWhenComplete() {
        assertEquals(Map.of("nodeId", "1", "controllerName", "controller", "storagePath", "/data", "wifiSsid", "home",
                "wifiPassword", "secret"), parameters(false, "home", "secret"));
    }

    @Test
    void testIncompleteWifiNetworkIsNotPassed() {
        assertEquals(BASE, parameters(false, "home", ""));
        assertEquals(BASE, parameters(false, "", "secret"));
    }

    @Test
    void testSystemBusIsAvailableWhenTheSocketExists(@TempDir Path dir) throws IOException {
        assertTrue(MatterControllerClient.isSystemBusAvailable(null, Files.createFile(dir.resolve("socket"))));
    }

    @Test
    void testSystemBusIsAvailableWhenAnAddressIsConfigured(@TempDir Path dir) {
        assertTrue(MatterControllerClient.isSystemBusAvailable("unix:path=/run/dbus/system_bus_socket",
                dir.resolve("missing")));
    }

    @Test
    void testSystemBusIsNotAvailableWithoutSocketAndAddress(@TempDir Path dir) {
        assertFalse(MatterControllerClient.isSystemBusAvailable(null, dir.resolve("missing")));
        assertFalse(MatterControllerClient.isSystemBusAvailable(" ", dir.resolve("missing")));
    }
}
