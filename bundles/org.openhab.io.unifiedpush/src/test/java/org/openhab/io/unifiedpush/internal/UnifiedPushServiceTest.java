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
import static org.mockito.Mockito.*;

import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.auth.UserRegistry;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.StorageService;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistration;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link UnifiedPushService}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class UnifiedPushServiceTest {

    private static final String AUTH = EcKeys.base64Url(new byte[16]);

    private final StorageService storageService = new VolatileStorageService();
    private final UserRegistry userRegistry = mock(UserRegistry.class);
    private @Nullable UnifiedPushService service;

    private UnifiedPushService createService(Map<String, @Nullable Object> configuration) {
        HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);
        when(httpClientFactory.getCommonHttpClient()).thenReturn(mock(HttpClient.class));
        UnifiedPushService created = new UnifiedPushService(storageService, httpClientFactory, userRegistry,
                configuration);
        service = created;
        return created;
    }

    @AfterEach
    void tearDown() {
        UnifiedPushService current = service;
        if (current != null) {
            current.deactivate();
        }
    }

    private static DeviceRegistration registration(String endpoint) throws GeneralSecurityException {
        String p256dh = EcKeys.base64Url(EcKeys.encodePublicKey((ECPublicKey) EcKeys.generateKeyPair().getPublic()));
        return new DeviceRegistration("phone", endpoint, p256dh, AUTH, "Phone", "sailfishos");
    }

    @Test
    void vapidKeyIsStableAcrossRestarts() {
        String first = createService(new HashMap<>()).getVapidPublicKey();
        createService(new HashMap<>()).deactivate();

        assertEquals(first, createService(new HashMap<>()).getVapidPublicKey());
        assertEquals(87, first.length(), "65 bytes base64url without padding");
    }

    @Test
    void registrationStoresCurrentVapidKey() throws Exception {
        UnifiedPushService service = createService(new HashMap<>());

        Device device = service.registerDevice("alice", registration("https://203.0.113.10/up/1"));

        assertEquals(service.getVapidPublicKey(), device.vapidKey());
        assertEquals(device, service.getDeviceRegistry().getDevice("alice", "phone"));
    }

    @Test
    void localEndpointIsRefusedAtRegistration() throws Exception {
        UnifiedPushService service = createService(new HashMap<>());

        RegistrationException e = assertThrows(RegistrationException.class,
                () -> service.registerDevice("alice", registration("https://127.0.0.1/up/1")));
        assertEquals(Reason.INVALID, e.getReason());
        assertTrue(service.getDeviceRegistry().getAllDevices().isEmpty());
    }

    @Test
    void localEndpointIsAcceptedWhenAllowed() throws Exception {
        UnifiedPushService service = createService(new HashMap<>(Map.of("allowPrivateEndpoints", true)));

        service.registerDevice("alice", registration("https://192.168.1.20/up/1"));

        assertEquals(1, service.getDeviceRegistry().getDevices("alice").size());
    }

    @Test
    void configurationChangesApplyToRegistration() throws Exception {
        UnifiedPushService service = createService(new HashMap<>());
        assertThrows(RegistrationException.class,
                () -> service.registerDevice("alice", registration("http://192.168.1.20/up/1")));

        service.modified(new HashMap<>(Map.of("allowPrivateEndpoints", true, "allowHttpEndpoints", true)));

        service.registerDevice("alice", registration("http://192.168.1.20/up/1"));
    }

    @Test
    void userRemovalListenerIsRegisteredAndRemoved() {
        UnifiedPushService service = createService(new HashMap<>());
        verify(userRegistry).addRegistryChangeListener(service.getDeviceRegistry());

        service.deactivate();
        this.service = null;

        verify(userRegistry).removeRegistryChangeListener(service.getDeviceRegistry());
    }

    @Test
    void testNotificationHasCloudFormat() {
        JsonObject json = JsonParser
                .parseString(UnifiedPushService.testNotification(Instant.parse("2026-12-09T10:00:00Z")))
                .getAsJsonObject();

        assertTrue(json.get("_id").getAsString().matches("[0-9a-f]{24}"));
        assertEquals("2026-12-09T10:00:00.000Z", json.get("created").getAsString());
        JsonObject payload = json.getAsJsonObject("payload");
        assertEquals("notification", payload.get("type").getAsString());
        assertEquals(json.get("message").getAsString(), payload.get("message").getAsString());
    }
}
