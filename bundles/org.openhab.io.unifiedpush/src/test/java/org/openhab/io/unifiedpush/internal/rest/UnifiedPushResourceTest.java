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
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.auth.Role;
import org.openhab.io.unifiedpush.internal.UnifiedPushService;
import org.openhab.io.unifiedpush.internal.push.PushResult;
import org.openhab.io.unifiedpush.internal.push.PushResult.Outcome;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;

import com.google.gson.Gson;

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
    private final UnifiedPushResource resource = new UnifiedPushResource(service);

    @BeforeEach
    void setUp() {
        when(service.getDeviceRegistry()).thenReturn(registry);
        when(service.getVapidPublicKey()).thenReturn("vapid-key");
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
                .thenThrow(new RegistrationException(Reason.LIMIT_EXCEEDED, "too many"));

        assertEquals(400, resource.registerDevice(user("alice", false), registration()).getStatus());
        assertEquals(409, resource.registerDevice(user("alice", false), registration()).getStatus());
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
}
