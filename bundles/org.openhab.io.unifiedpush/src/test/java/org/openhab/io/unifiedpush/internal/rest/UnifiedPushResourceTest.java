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
package org.openhab.io.unifiedpush.internal.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.auth.Role;
import org.openhab.io.unifiedpush.internal.UnifiedPushService;
import org.openhab.io.unifiedpush.internal.notification.Notification;
import org.openhab.io.unifiedpush.internal.notification.NotificationHistory;
import org.openhab.io.unifiedpush.internal.notification.NotificationIds;
import org.openhab.io.unifiedpush.internal.push.PushResult;
import org.openhab.io.unifiedpush.internal.push.PushResult.Outcome;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;

/**
 * Tests for {@link UnifiedPushResource}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class UnifiedPushResourceTest {

    private static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");

    private final UnifiedPushService service = mock(UnifiedPushService.class);
    private final DeviceRegistry registry = mock(DeviceRegistry.class);
    private final NotificationHistory history = new NotificationHistory(
            new NotificationHistory.Settings(100, Duration.ofDays(30)));
    private final UnifiedPushResource resource = new UnifiedPushResource(service);
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    @BeforeEach
    void setUp() {
        when(service.getDeviceRegistry()).thenReturn(registry);
        when(service.getVapidPublicKey()).thenReturn("vapid-key");
        when(service.getHistory()).thenReturn(history);
    }

    private static SecurityContext user(String name, boolean admin) {
        SecurityContext context = mock(SecurityContext.class);
        Principal principal = () -> name;
        when(context.getUserPrincipal()).thenReturn(principal);
        when(context.isUserInRole(Role.USER)).thenReturn(true);
        when(context.isUserInRole(Role.ADMIN)).thenReturn(admin);
        return context;
    }

    /** Like core's context for the implicit user role: user role, but no principal. */
    private static SecurityContext anonymous() {
        SecurityContext context = mock(SecurityContext.class);
        when(context.isUserInRole(Role.USER)).thenReturn(true);
        return context;
    }

    private static Device device(String user, String deviceId) {
        return new Device(deviceId, user, "https://push.example.org/up/secret", "p256dh", "auth", "Phone", "sailfishos",
                "vapid-key", T0, T0, null, null, null);
    }

    private static RegistrationDTO registration() {
        RegistrationDTO dto = new RegistrationDTO();
        dto.deviceId = "phone";
        dto.endpoint = "https://push.example.org/up/secret";
        dto.p256dh = "p256dh";
        dto.auth = "auth";
        return dto;
    }

    @Test
    void vapidKeyIsReturned() {
        Response response = resource.getVapidKey();

        assertEquals(200, response.getStatus());
        assertEquals("vapid-key", ((VapidKeyDTO) response.getEntity()).publicKey);
    }

    @Test
    void anonymousRequestsAreRejected() throws Exception {
        SecurityContext anonymous = anonymous();

        assertEquals(401, resource.registerDevice(anonymous, registration()).getStatus());
        assertEquals(401, resource.getDevices(anonymous).getStatus());
        assertEquals(401, resource.deleteDevice(anonymous, "phone", null).getStatus());
        assertEquals(401, resource.testDevice(anonymous, "phone").toCompletableFuture().get().getStatus());
        assertEquals(401, resource.getNotifications(anonymous, 20, 0, null).getStatus());
        assertEquals(401, resource.getNotification(anonymous, "id").getStatus());
        verify(service, never()).registerDevice(any(), any());
        verifyNoInteractions(registry);
    }

    @Test
    void registerUsesAuthenticatedUser() throws RegistrationException {
        when(service.registerDevice(eq("alice"), any())).thenReturn(device("alice", "phone"));

        Response response = resource.registerDevice(user("alice", false), registration());

        assertEquals(200, response.getStatus());
        DeviceDTO dto = (DeviceDTO) response.getEntity();
        assertEquals("alice", dto.user);
        assertEquals("https://push.example.org", dto.endpointOrigin);
        assertEquals("2026-12-09T10:00:00.000Z", dto.created);
        verify(service).registerDevice(eq("alice"), any());
    }

    @Test
    void refusedRegistrationMapsToStatus() throws RegistrationException {
        when(service.registerDevice(eq("alice"), any()))
                .thenThrow(new RegistrationException(Reason.INVALID, "endpoint is missing"))
                .thenThrow(new RegistrationException(Reason.LIMIT_EXCEEDED, "too many"))
                .thenThrow(new RegistrationException(Reason.UNAVAILABLE, "cannot resolve"));

        assertEquals(400, resource.registerDevice(user("alice", false), registration()).getStatus());
        assertEquals(409, resource.registerDevice(user("alice", false), registration()).getStatus());
        assertEquals(503, resource.registerDevice(user("alice", false), registration()).getStatus());
        assertEquals(400, resource.registerDevice(user("alice", false), null).getStatus());
    }

    @Test
    void usersSeeOwnDevicesAdminsSeeAll() {
        when(registry.getDevices("alice")).thenReturn(List.of(device("alice", "a")));
        when(registry.getAllDevices()).thenReturn(List.of(device("alice", "a"), device("bob", "b")));

        assertEquals(1, entityList(resource.getDevices(user("alice", false))).size());
        assertEquals(2, entityList(resource.getDevices(user("admin", true))).size());
    }

    @SuppressWarnings("unchecked")
    private static List<DeviceDTO> entityList(Response response) {
        assertEquals(200, response.getStatus());
        return (List<DeviceDTO>) response.getEntity();
    }

    @Test
    void deviceListContainsNoSecrets() {
        when(registry.getDevices("alice")).thenReturn(List.of(device("alice", "a")));

        DeviceDTO dto = entityList(resource.getDevices(user("alice", false))).getFirst();

        assertEquals("https://push.example.org", dto.endpointOrigin);
        assertFalse(new Gson().toJson(dto).contains("secret"));
    }

    @Test
    void deleteOwnDevice() {
        when(registry.remove("alice", "a")).thenReturn(true);

        assertEquals(204, resource.deleteDevice(user("alice", false), "a", null).getStatus());
        assertEquals(404, resource.deleteDevice(user("alice", false), "unknown", null).getStatus());
    }

    @Test
    void onlyAdminsDeleteDevicesOfOtherUsers() {
        when(registry.remove("bob", "b")).thenReturn(true);

        assertEquals(403, resource.deleteDevice(user("alice", false), "b", "bob").getStatus());
        verify(registry, never()).remove("bob", "b");

        assertEquals(204, resource.deleteDevice(user("admin", true), "b", "bob").getStatus());
        verify(registry).remove("bob", "b");
    }

    @Test
    void testNotificationReturnsOutcomeOnly() throws Exception {
        Device device = device("alice", "a");
        when(registry.getDevice("alice", "a")).thenReturn(device);
        when(service.sendTestNotification(device))
                .thenReturn(CompletableFuture.completedFuture(new PushResult(Outcome.DELIVERED, 201, "delivered")));

        Response response = resource.testDevice(user("alice", false), "a").toCompletableFuture().get(5,
                TimeUnit.SECONDS);

        assertEquals(200, response.getStatus());
        TestResultDTO result = (TestResultDTO) response.getEntity();
        assertEquals("DELIVERED", result.outcome);
        assertEquals(201, result.status);
    }

    @Test
    void testNotificationOnlyForOwnDevices() throws Exception {
        when(registry.getDevice("bob", "b")).thenReturn(device("bob", "b"));

        Response response = resource.testDevice(user("alice", false), "b").toCompletableFuture().get(5,
                TimeUnit.SECONDS);

        assertEquals(404, response.getStatus());
        verify(service, never()).sendTestNotification(any());
    }

    @Test
    void blankPrincipalIsRejected() {
        assertEquals(401, resource.getDevices(user(" ", false)).getStatus());
    }

    private Notification addNotification(String user, String message, long minutesAgo) {
        Notification notification = Notification.notification(now.minus(Duration.ofMinutes(minutesAgo)), user, message,
                null, null, null, null, null, null);
        history.add(notification);
        return notification;
    }

    private static JsonArray entries(Response response) {
        assertEquals(200, response.getStatus());
        return (JsonArray) response.getEntity();
    }

    private static List<String> messages(Response response) {
        return entries(response).asList().stream().map(e -> e.getAsJsonObject().get("message").getAsString()).toList();
    }

    @Test
    void notificationsOfUserAndBroadcastsNewestFirst() {
        addNotification("alice", "old", 30);
        addNotification("bob", "not for alice", 20);
        history.add(Notification.log(now.minus(Duration.ofMinutes(10)), "log entry", null, null));
        addNotification("alice", "new", 5);

        assertEquals(List.of("new", "log entry", "old"),
                messages(resource.getNotifications(user("alice", false), 20, 0, null)));
    }

    @Test
    void notificationsAreInCloudFormat() {
        Notification notification = addNotification("alice", "Garage door open", 1);

        JsonObject entry = entries(resource.getNotifications(user("alice", false), 20, 0, null)).get(0)
                .getAsJsonObject();

        assertEquals(notification.id(), entry.get("_id").getAsString());
        assertEquals(NotificationIds.formatCreated(notification.created()), entry.get("created").getAsString());
        assertEquals("notification", entry.getAsJsonObject("payload").get("type").getAsString());
    }

    @Test
    void notificationsArePaged() {
        for (int i = 1; i <= 5; i++) {
            addNotification("alice", "n" + i, 10 - i);
        }

        assertEquals(List.of("n5", "n4"), messages(resource.getNotifications(user("alice", false), 2, 0, null)));
        assertEquals(List.of("n3", "n2"), messages(resource.getNotifications(user("alice", false), 2, 2, null)));
        assertEquals(List.of("n1"), messages(resource.getNotifications(user("alice", false), 2, 4, null)));
    }

    @Test
    void limitIsCapped() {
        for (int i = 0; i < UnifiedPushResource.MAX_LIMIT + 5; i++) {
            addNotification("alice", "n" + i, 0);
        }

        assertEquals(UnifiedPushResource.MAX_LIMIT,
                entries(resource.getNotifications(user("alice", false), 1000, 0, null)).size());
    }

    @Test
    void sinceIsExclusive() {
        Notification older = addNotification("alice", "older", 10);
        addNotification("alice", "newer", 5);

        String olderCreated = NotificationIds.formatCreated(older.created());

        assertEquals(List.of("newer"), messages(resource.getNotifications(user("alice", false), 20, 0, olderCreated)));
        assertEquals(List.of("newer", "older"),
                messages(resource.getNotifications(user("alice", false), 20, 0, "2000-01-01T00:00:00+01:00")));
    }

    @Test
    void sinceOfNewestEntryReturnsNothing() {
        Notification notification = Notification.notification(now.plusNanos(400_000), "alice", "sub-millisecond", null,
                null, null, null, null, null);
        history.add(notification);
        String created = entries(resource.getNotifications(user("alice", false), 20, 0, null)).get(0).getAsJsonObject()
                .get("created").getAsString();

        assertEquals(List.of(), messages(resource.getNotifications(user("alice", false), 20, 0, created)));
    }

    @Test
    void invalidParametersAreRejected() {
        assertEquals(400, resource.getNotifications(user("alice", false), 0, 0, null).getStatus());
        assertEquals(400, resource.getNotifications(user("alice", false), 20, -1, null).getStatus());
        assertEquals(400, resource.getNotifications(user("alice", false), 20, 0, "yesterday").getStatus());
    }

    @Test
    void singleNotificationOnlyIfVisible() {
        Notification own = addNotification("alice", "own", 1);
        Notification other = addNotification("bob", "other", 1);

        Response response = resource.getNotification(user("alice", false), own.id());
        assertEquals(200, response.getStatus());
        assertEquals("own", ((JsonElement) response.getEntity()).getAsJsonObject().get("message").getAsString());
        assertEquals(404, resource.getNotification(user("alice", false), other.id()).getStatus());
        assertEquals(404, resource.getNotification(user("alice", false), "unknown").getStatus());
    }
}
