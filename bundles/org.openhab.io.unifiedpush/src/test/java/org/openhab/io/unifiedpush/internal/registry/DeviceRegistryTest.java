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
package org.openhab.io.unifiedpush.internal.registry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.core.auth.User;
import org.openhab.core.test.storage.VolatileStorage;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;

/**
 * Tests for {@link DeviceRegistry}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class DeviceRegistryTest {

    private static final String VAPID_KEY = "vapid-public-key";
    private static final String ENDPOINT = "https://push.example.org/up/abc123";
    private static final String OTHER_ENDPOINT = "https://push.example.org/up/def456";
    private static final String AUTH = EcKeys.base64Url(new byte[16]);
    private static final String P256DH = newP256dh();
    private static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");

    private final VolatileStorage<Device> storage = new VolatileStorage<>();
    private final Clock clock = mock(Clock.class);
    private DeviceRegistry registry = createRegistry(new DeviceRegistry.Settings(20, false));

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(T0);
    }

    private DeviceRegistry createRegistry(DeviceRegistry.Settings settings) {
        return new DeviceRegistry(storage, VAPID_KEY, new EndpointPolicy(), clock, settings);
    }

    private static String newP256dh() {
        try {
            return EcKeys.base64Url(EcKeys.encodePublicKey((ECPublicKey) EcKeys.generateKeyPair().getPublic()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DeviceRegistration registration(String deviceId, String endpoint) {
        return new DeviceRegistration(deviceId, endpoint, P256DH, AUTH, "Phone", "sailfishos");
    }

    @Test
    void registerStoresDevice() throws RegistrationException {
        Device device = registry.register("alice",
                new DeviceRegistration("phone-1", ENDPOINT, P256DH, AUTH + "==", "  My phone ", "sailfishos"));

        assertEquals("phone-1", device.deviceId());
        assertEquals("alice", device.user());
        assertEquals(ENDPOINT, device.endpoint());
        assertEquals(P256DH, device.p256dh());
        assertEquals(AUTH, device.auth(), "keys are stored without padding");
        assertEquals("My phone", device.deviceName());
        assertEquals("sailfishos", device.platform());
        assertEquals(VAPID_KEY, device.vapidKey());
        assertEquals(T0, device.created());
        assertEquals(T0, device.lastUpdated());
        assertNull(device.lastSuccess());
        assertNull(device.lastError());
        assertEquals(device, registry.getDevice("alice", "phone-1"));
    }

    @Test
    void optionalTextsDefaultToEmpty() throws RegistrationException {
        Device device = registry.register("alice",
                new DeviceRegistration("phone-1", ENDPOINT, P256DH, AUTH, null, null));

        assertEquals("", device.deviceName());
        assertEquals("", device.platform());
    }

    @Test
    void registerAgainWithNewEndpointReplacesSubscription() throws RegistrationException {
        registry.register("alice", registration("phone-1", ENDPOINT));
        Device registered = registry.getDevice("alice", "phone-1");
        registry.pushSucceeded(requireNonNull(registered));

        when(clock.instant()).thenReturn(T0.plusSeconds(60));
        Device updated = registry.register("alice", registration("phone-1", OTHER_ENDPOINT));

        assertEquals(OTHER_ENDPOINT, updated.endpoint());
        assertEquals(T0, updated.created());
        assertEquals(T0.plusSeconds(60), updated.lastUpdated());
        assertNull(updated.lastSuccess(), "delivery state belongs to the old subscription");
        assertEquals(1, registry.getDevices("alice").size());
    }

    @Test
    void registerAgainWithSameSubscriptionKeepsDeliveryState() throws RegistrationException {
        Device device = registry.register("alice", registration("phone-1", ENDPOINT));
        registry.pushSucceeded(device);

        when(clock.instant()).thenReturn(T0.plusSeconds(60));
        Device updated = registry.register("alice",
                new DeviceRegistration("phone-1", ENDPOINT, P256DH, AUTH, "Renamed", "sailfishos"));

        assertEquals("Renamed", updated.deviceName());
        assertEquals(T0, updated.lastSuccess());
        assertEquals(T0.plusSeconds(60), updated.lastUpdated());
    }

    @Test
    void deviceIdIsUniquePerUserOnly() throws RegistrationException {
        registry.register("alice", registration("phone", ENDPOINT));
        registry.register("bob", registration("phone", OTHER_ENDPOINT));

        assertEquals(ENDPOINT, requireNonNull(registry.getDevice("alice", "phone")).endpoint());
        assertEquals(OTHER_ENDPOINT, requireNonNull(registry.getDevice("bob", "phone")).endpoint());
    }

    @Test
    void sameEndpointRegisteredAgainRemovesOldDevice() throws RegistrationException {
        registry.register("alice", registration("old-install", ENDPOINT));
        registry.register("bob", registration("phone", OTHER_ENDPOINT));

        registry.register("bob", registration("new-install", ENDPOINT));

        assertNull(registry.getDevice("alice", "old-install"));
        assertEquals(List.of("phone", "new-install"),
                registry.getDevices("bob").stream().map(Device::deviceId).toList());
    }

    @Test
    void deviceLimitPerUser() throws RegistrationException {
        registry = createRegistry(new DeviceRegistry.Settings(2, false));
        registry.register("alice", registration("a", "https://push.example.org/1"));
        registry.register("alice", registration("b", "https://push.example.org/2"));

        RegistrationException e = assertThrows(RegistrationException.class,
                () -> registry.register("alice", registration("c", "https://push.example.org/3")));
        assertEquals(Reason.LIMIT_EXCEEDED, e.getReason());

        // updating an existing device and registering for another user is still possible
        registry.register("alice", registration("b", "https://push.example.org/2b"));
        registry.register("bob", registration("c", "https://push.example.org/3"));
    }

    @Test
    void newIdForOwnEndpointReplacesDeviceAtLimit() throws RegistrationException {
        registry = createRegistry(new DeviceRegistry.Settings(2, false));
        registry.register("alice", registration("a", "https://push.example.org/1"));
        registry.register("alice", registration("b", "https://push.example.org/2"));

        registry.register("alice", registration("c", "https://push.example.org/2"));

        assertEquals(Set.of("a", "c"),
                registry.getDevices("alice").stream().map(Device::deviceId).collect(Collectors.toSet()));
    }

    @Test
    void updatedSettingsApply() throws RegistrationException {
        assertThrows(RegistrationException.class,
                () -> registry.register("alice", registration("a", "http://ntfy.local/up1")));

        registry.updateSettings(new DeviceRegistry.Settings(20, true));

        registry.register("alice", registration("a", "http://ntfy.local/up1"));
    }

    static Stream<Arguments> invalidRegistrations() {
        String offCurve = EcKeys.base64Url(pointWith((byte) 1));
        return Stream.of( //
                Arguments.of(new DeviceRegistration(null, ENDPOINT, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("", ENDPOINT, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a@b", ENDPOINT, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a b", ENDPOINT, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("x".repeat(65), ENDPOINT, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", null, P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "http://push.example.org/up", P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "ftp://push.example.org/up", P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "https://u:p@push.example.org/up", P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "/relative/path", P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "https://push.example.org/ x", P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", "https://push.example.org/" + "x".repeat(2048), P256DH, AUTH,
                        null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, null, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, AUTH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, offCurve, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, "not base64!", AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH + P256DH, AUTH, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH, null, null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH, EcKeys.base64Url(new byte[15]), null, null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH, AUTH, "x".repeat(101), null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH, AUTH, "line\nbreak", null)),
                Arguments.of(new DeviceRegistration("a", ENDPOINT, P256DH, AUTH, null, "x".repeat(51))));
    }

    private static byte[] pointWith(byte coordinateByte) {
        byte[] point = new byte[EcKeys.PUBLIC_KEY_LENGTH];
        Arrays.fill(point, coordinateByte);
        point[0] = 0x04;
        return point;
    }

    @ParameterizedTest
    @MethodSource("invalidRegistrations")
    void invalidRegistrationIsRejected(DeviceRegistration registration) {
        RegistrationException e = assertThrows(RegistrationException.class,
                () -> registry.register("alice", registration));
        assertEquals(Reason.INVALID, e.getReason());
        assertFalse(String.valueOf(e.getMessage()).contains(P256DH), "message must not contain keys");
        assertTrue(registry.getAllDevices().isEmpty());
    }

    @Test
    void blankUserIsRejected() {
        assertThrows(RegistrationException.class, () -> registry.register(" ", registration("a", ENDPOINT)));
    }

    @Test
    void listsDevicesPerUserAndAll() throws RegistrationException {
        registry.register("bob", registration("b1", "https://push.example.org/b1"));
        when(clock.instant()).thenReturn(T0.plusSeconds(1));
        registry.register("alice", registration("a2", "https://push.example.org/a2"));
        when(clock.instant()).thenReturn(T0.minusSeconds(1));
        registry.register("alice", registration("a1", "https://push.example.org/a1"));

        assertEquals(List.of("a1", "a2"), registry.getDevices("alice").stream().map(Device::deviceId).toList());
        assertEquals(List.of("a1", "a2", "b1"), registry.getAllDevices().stream().map(Device::deviceId).toList());
        assertTrue(registry.getDevices("carol").isEmpty());
    }

    @Test
    void removeDevice() throws RegistrationException {
        registry.register("alice", registration("a", ENDPOINT));

        assertFalse(registry.remove("bob", "a"), "devices of other users are not affected");
        assertTrue(registry.remove("alice", "a"));
        assertFalse(registry.remove("alice", "a"));
        assertTrue(registry.getAllDevices().isEmpty());
    }

    @Test
    void removedUserLosesAllDevices() throws RegistrationException {
        registry.register("alice", registration("a1", "https://push.example.org/a1"));
        registry.register("alice", registration("a2", "https://push.example.org/a2"));
        registry.register("bob", registration("b1", "https://push.example.org/b1"));
        User alice = mock(User.class);
        when(alice.getName()).thenReturn("alice");

        registry.removed(alice);

        assertTrue(registry.getDevices("alice").isEmpty());
        assertEquals(1, registry.getDevices("bob").size());
    }

    @Test
    void pushResultsAreRecorded() throws RegistrationException {
        Device device = registry.register("alice", registration("a", ENDPOINT));

        when(clock.instant()).thenReturn(T0.plusSeconds(10));
        registry.pushSucceeded(device);
        when(clock.instant()).thenReturn(T0.plusSeconds(20));
        registry.pushFailed(device, "push service answered 403");

        Device stored = requireNonNull(registry.getDevice("alice", "a"));
        assertEquals(T0.plusSeconds(10), stored.lastSuccess());
        assertEquals(T0.plusSeconds(20), stored.lastErrorTime());
        assertEquals("push service answered 403", stored.lastError());
    }

    @Test
    void goneSubscriptionRemovesDevice() throws RegistrationException {
        Device device = registry.register("alice", registration("a", ENDPOINT));

        registry.subscriptionGone(device);

        assertNull(registry.getDevice("alice", "a"));
    }

    @Test
    void resultForOldSubscriptionIsIgnored() throws RegistrationException {
        Device old = registry.register("alice", registration("a", ENDPOINT));
        registry.register("alice", registration("a", OTHER_ENDPOINT));

        registry.subscriptionGone(old);
        registry.pushFailed(old, "failed");

        Device stored = requireNonNull(registry.getDevice("alice", "a"));
        assertEquals(OTHER_ENDPOINT, stored.endpoint());
        assertNull(stored.lastError());
    }

    @Test
    void resultForRemovedDeviceDoesNotRecreateIt() throws RegistrationException {
        Device device = registry.register("alice", registration("a", ENDPOINT));
        registry.remove("alice", "a");

        registry.pushSucceeded(device);
        registry.pushFailed(device, "failed");

        assertNull(registry.getDevice("alice", "a"));
    }

    @Test
    void devicesNotSeenForTooLongAreRemoved() throws RegistrationException {
        registry.register("alice", registration("old", "https://push.example.org/old"));
        when(clock.instant()).thenReturn(T0.plus(Duration.ofDays(100)));
        Device recent = registry.register("alice", registration("recent", "https://push.example.org/recent"));
        // a successful push does not count as seen
        when(clock.instant()).thenReturn(T0.plus(Duration.ofDays(179)));
        registry.pushSucceeded(requireNonNull(registry.getDevice("alice", "old")));

        when(clock.instant()).thenReturn(T0.plus(Duration.ofDays(181)));
        List<Device> removed = registry.removeNotSeenFor(Duration.ofDays(180));

        assertEquals(List.of("old"), removed.stream().map(Device::deviceId).toList());
        assertEquals(List.of(recent.deviceId()), registry.getDevices("alice").stream().map(Device::deviceId).toList());
    }

    @Test
    void toStringHidesSecrets() throws RegistrationException {
        Device device = registry.register("alice", registration("a", ENDPOINT));

        assertEquals("https://push.example.org", device.endpointOrigin());
        String text = device + " " + registration("a", ENDPOINT);
        assertFalse(text.contains("abc123"));
        assertFalse(text.contains(P256DH));
        assertFalse(text.contains(AUTH));
    }

    private static Device requireNonNull(@Nullable Device device) {
        assertNotNull(device);
        return java.util.Objects.requireNonNull(device);
    }
}
