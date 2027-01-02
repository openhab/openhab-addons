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
package org.openhab.io.unifiedpush.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.io.console.Console;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;

/**
 * Tests for {@link UnifiedPushConsoleCommandExtension}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class UnifiedPushConsoleCommandExtensionTest {

    private static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");

    private final UnifiedPushService service = mock(UnifiedPushService.class);
    private final DeviceRegistry registry = mock(DeviceRegistry.class);
    private final Console console = mock(Console.class);
    private final List<String> output = new ArrayList<>();
    private final UnifiedPushConsoleCommandExtension extension = new UnifiedPushConsoleCommandExtension(service);

    @BeforeEach
    void setUp() {
        when(service.getDeviceRegistry()).thenReturn(registry);
        doAnswer(invocation -> output.add(invocation.getArgument(0))).when(console).println(anyString());
    }

    private static Device device(String user, String deviceId) {
        return new Device(deviceId, user, "https://push.example.org/up/secret", "p256dh", "auth", "Phone", "sailfishos",
                "vapid", T0, T0, null, null, "push service answered 403");
    }

    @Test
    void listAllDevicesWithoutSecrets() {
        when(registry.getAllDevices()).thenReturn(List.of(device("alice", "a"), device("bob", "b")));

        extension.execute(new String[] { "devices", "list" }, console);

        assertEquals(2, output.size());
        assertTrue(output.getFirst().startsWith("alice / a: 'Phone' (sailfishos) via https://push.example.org"),
                output.getFirst());
        assertTrue(output.getFirst().contains("2026-12-09T10:00:00.000Z"));
        assertTrue(output.getFirst().contains("last error: push service answered 403"));
        assertTrue(output.stream().noneMatch(line -> line.contains("secret")));
    }

    @Test
    void listDevicesOfUser() {
        when(registry.getDevices("alice")).thenReturn(List.of());

        extension.execute(new String[] { "devices", "list", "alice" }, console);

        assertEquals(List.of("No devices registered."), output);
    }

    @Test
    void removeDevice() {
        when(registry.remove("alice", "a")).thenReturn(true);

        extension.execute(new String[] { "devices", "remove", "alice", "a" }, console);
        extension.execute(new String[] { "devices", "remove", "alice", "x" }, console);

        assertEquals(List.of("Device removed.", "No device 'x' of user 'alice'."), output);
    }

    @Test
    void removeAllDevicesOfUser() {
        when(registry.removeAll("alice")).thenReturn(2);

        extension.execute(new String[] { "devices", "removeall", "alice" }, console);

        assertEquals(List.of("2 device(s) removed."), output);
    }

    @Test
    void invalidArgumentsPrintUsage() {
        extension.execute(new String[] { "devices", "remove", "alice" }, console);
        extension.execute(new String[] { "unknown" }, console);
        extension.execute(new String[0], console);

        verify(registry, never()).remove(anyString(), anyString());
        verify(console, atLeast(3)).printUsage(anyString());
    }
}
