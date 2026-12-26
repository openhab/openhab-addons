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
import org.openhab.core.auth.User;
import org.openhab.core.auth.UserRegistry;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.StorageService;
import org.openhab.core.test.storage.VolatileStorageService;
import org.openhab.io.unifiedpush.UnifiedPushAction;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.notification.Notification;
import org.openhab.io.unifiedpush.internal.push.PushMessage.Urgency;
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
    void expiryKeepsRecentDevicesAndCanBeDisabled() throws Exception {
        UnifiedPushService service = createService(new HashMap<>(Map.of("deviceExpiryDays", 0)));
        service.registerDevice("alice", registration("https://203.0.113.10/up/1"));

        service.removeExpiredDevices();
        service.modified(new HashMap<>(Map.of("deviceExpiryDays", 1)));
        service.removeExpiredDevices();

        assertEquals(1, service.getDeviceRegistry().getDevices("alice").size(), "registered just now");
    }

    @Test
    void notificationsForUnknownUsersAreDropped() {
        UnifiedPushService service = createService(new HashMap<>());

        service.dispatch(notification("ghost", null, null));

        assertTrue(service.getHistory().get("ghost", null, 0, 20).isEmpty());
    }

    @Test
    void notificationsWithoutDevicesAreKeptInHistory() {
        UnifiedPushService service = createService(new HashMap<>());
        when(userRegistry.get("alice")).thenReturn(mock(User.class));

        service.dispatch(notification("alice", null, null));
        service.dispatch(Notification.log(Instant.now(), "Backup done", null, null));

        assertEquals(2, service.getHistory().get("alice", null, 0, 20).size());
        assertEquals(1, service.getHistory().get("bob", null, 0, 20).size(), "log notifications are for all users");
    }

    @Test
    void hideWithoutReferenceIdAndTagIsDropped() {
        UnifiedPushService service = createService(new HashMap<>());

        service.dispatch(Notification.hide(Instant.now(), null, "", null));

        assertTrue(service.getHistory().get("alice", null, 0, 20).isEmpty());
    }

    @Test
    void urgencyFromTag() {
        assertEquals(Urgency.HIGH, UnifiedPushService.urgency(notification("alice", "Alarm", null)));
        assertEquals(Urgency.HIGH, UnifiedPushService.urgency(notification("alice", "critical", null)));
        assertEquals(Urgency.NORMAL, UnifiedPushService.urgency(notification("alice", "warning", null)));
        assertEquals(Urgency.NORMAL, UnifiedPushService.urgency(notification("alice", null, null)));
        assertEquals(Urgency.NORMAL, UnifiedPushService.urgency(Notification.hide(Instant.now(), null, null, "alarm")));
    }

    @Test
    void topicFromReferenceId() {
        String topic = UnifiedPushService.topic("garage-door");

        assertNotNull(topic);
        assertTrue(topic.matches("[A-Za-z0-9_-]{32}"), topic);
        assertEquals(topic, UnifiedPushService.topic("garage-door"));
        assertNotEquals(topic, UnifiedPushService.topic("front-door"));
        assertNull(UnifiedPushService.topic(null));
    }

    @Test
    void actionServiceIsRegisteredWhileActive() {
        UnifiedPushService service = createService(new HashMap<>());
        when(userRegistry.get("alice")).thenReturn(mock(User.class));
        assertEquals(UnifiedPushAction.class, service.getActionClass());

        UnifiedPushAction.sendUnifiedPushNotification("alice", "Hello");
        assertEquals(1, service.getHistory().get("alice", null, 0, 20).size());

        service.deactivate();
        this.service = null;
        UnifiedPushAction.sendUnifiedPushNotification("alice", "Hello again");
        assertEquals(1, service.getHistory().get("alice", null, 0, 20).size());
    }

    private static Notification notification(String user, @Nullable String tag, @Nullable String referenceId) {
        return Notification.notification(Instant.now(), user, "Hello", null, tag, null, referenceId, null, null);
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
