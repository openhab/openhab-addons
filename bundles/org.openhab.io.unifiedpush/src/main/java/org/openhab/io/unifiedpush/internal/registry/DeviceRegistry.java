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

import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.User;
import org.openhab.core.common.registry.RegistryChangeListener;
import org.openhab.core.storage.Storage;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy.EndpointNotAllowedException;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Persistent registry of the devices that receive push notifications.
 * <p>
 * Devices are identified by user and device id. All modifications are serialized, so that the per-user limit and
 * the endpoint uniqueness hold. Updates after a push only apply while the device is still registered with the
 * endpoint the push was sent to, so a result that arrives after a re-registration or removal changes nothing.
 * <p>
 * The registry also listens to the {@code UserRegistry} and deletes the devices of removed users.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class DeviceRegistry implements RegistryChangeListener<User> {

    public static final int MAX_ENDPOINT_LENGTH = 2048;
    static final int MAX_KEY_LENGTH = 128;
    static final int MAX_DEVICE_NAME_LENGTH = 100;
    static final int MAX_PLATFORM_LENGTH = 50;

    /** Device ids must not contain {@code @}, which separates them from the user name in the storage key. */
    private static final Pattern DEVICE_ID_PATTERN = Pattern.compile("[A-Za-z0-9._:~-]{1,64}");
    private static final char KEY_SEPARATOR = '@';

    public record Settings(int maxDevicesPerUser, boolean allowHttpEndpoints) {
    }

    private final Logger logger = LoggerFactory.getLogger(DeviceRegistry.class);

    private final Storage<Device> storage;
    private final String vapidKey;
    private final EndpointPolicy endpointPolicy;
    private final Clock clock;
    private volatile Settings settings;

    /**
     * @param storage the storage holding the devices
     * @param vapidKey the current VAPID public key, stored with every registration
     * @param settings the initial settings
     */
    public DeviceRegistry(Storage<Device> storage, String vapidKey, Settings settings) {
        this(storage, vapidKey, new EndpointPolicy(), Clock.systemUTC(), settings);
    }

    DeviceRegistry(Storage<Device> storage, String vapidKey, EndpointPolicy endpointPolicy, Clock clock,
            Settings settings) {
        this.storage = storage;
        this.vapidKey = vapidKey;
        this.endpointPolicy = endpointPolicy;
        this.clock = clock;
        this.settings = settings;
    }

    public void updateSettings(Settings settings) {
        this.settings = settings;
    }

    /**
     * Registers a device of a user or updates its registration. Another device registered with the same
     * endpoint, of any user, is removed, because an endpoint belongs to exactly one subscription and the newest
     * registration wins.
     *
     * @param user the authenticated user, never taken from the request
     * @return the stored device
     * @throws RegistrationException if the registration is invalid or the user has too many devices
     */
    public synchronized Device register(String user, DeviceRegistration registration) throws RegistrationException {
        if (user.isBlank()) {
            throw new RegistrationException(Reason.INVALID, "user is missing");
        }
        Settings current = settings;
        String deviceId = validateDeviceId(registration.deviceId());
        String endpoint = validateEndpoint(registration.endpoint(), current.allowHttpEndpoints());
        String p256dh = validateP256dh(registration.p256dh());
        String auth = validateAuth(registration.auth());
        String deviceName = validateText("deviceName", registration.deviceName(), MAX_DEVICE_NAME_LENGTH);
        String platform = validateText("platform", registration.platform(), MAX_PLATFORM_LENGTH);

        String key = key(user, deviceId);
        Device existing = storage.get(key);
        // a device of the same user with this endpoint is replaced below, so it does not count
        if (existing == null && getDevices(user).stream().filter(d -> !d.endpoint().equals(endpoint)).count() >= current
                .maxDevicesPerUser()) {
            throw new RegistrationException(Reason.LIMIT_EXCEEDED,
                    "maximum number of " + current.maxDevicesPerUser() + " devices reached");
        }

        removeOtherDevicesWithEndpoint(endpoint, key);

        Instant now = clock.instant();
        Device device;
        if (existing != null && existing.endpoint().equals(endpoint) && existing.p256dh().equals(p256dh)
                && existing.auth().equals(auth)) {
            // same subscription: keep the delivery state
            device = new Device(deviceId, user, endpoint, p256dh, auth, deviceName, platform, vapidKey,
                    existing.created(), now, existing.lastSuccess(), existing.lastErrorTime(), existing.lastError());
        } else {
            Instant created = existing != null ? existing.created() : now;
            device = new Device(deviceId, user, endpoint, p256dh, auth, deviceName, platform, vapidKey, created, now,
                    null, null, null);
        }
        storage.put(key, device);
        logger.debug("{} {}", existing == null ? "Registered" : "Updated", device);
        return device;
    }

    public @Nullable Device getDevice(String user, String deviceId) {
        return storage.get(key(user, deviceId));
    }

    /**
     * Returns the devices of a user, oldest registration first.
     */
    public List<Device> getDevices(String user) {
        return storage.getValues().stream().filter(Objects::nonNull).map(Objects::requireNonNull)
                .filter(device -> device.user().equals(user)).sorted(Comparator.comparing(Device::created)).toList();
    }

    /**
     * Returns the devices of all users, ordered by user and registration.
     */
    public List<Device> getAllDevices() {
        return storage.getValues().stream().filter(Objects::nonNull).map(Objects::requireNonNull)
                .sorted(Comparator.comparing(Device::user).thenComparing(Device::created)).toList();
    }

    /**
     * Removes a device.
     *
     * @return {@code true} if the device was registered
     */
    public synchronized boolean remove(String user, String deviceId) {
        Device removed = storage.remove(key(user, deviceId));
        if (removed != null) {
            logger.debug("Removed {}", removed);
        }
        return removed != null;
    }

    /**
     * Removes all devices of a user.
     *
     * @return the number of removed devices
     */
    public synchronized int removeAll(String user) {
        List<Device> devices = getDevices(user);
        devices.forEach(device -> storage.remove(key(device.user(), device.deviceId())));
        if (!devices.isEmpty()) {
            logger.debug("Removed {} device(s) of user '{}'", devices.size(), user);
        }
        return devices.size();
    }

    /**
     * Removes the devices that have not registered again for longer than the given time. Clients register on every
     * start, so the time of the last registration tells when a device was last seen. Successful pushes do not count:
     * some push services accept messages for abandoned subscriptions forever.
     *
     * @return the removed devices
     */
    public synchronized List<Device> removeNotSeenFor(Duration maxAge) {
        Instant cutoff = clock.instant().minus(maxAge);
        List<Device> expired = getAllDevices().stream().filter(device -> device.lastUpdated().isBefore(cutoff))
                .toList();
        expired.forEach(device -> {
            storage.remove(key(device.user(), device.deviceId()));
            logger.debug("Removed {}, not seen since {}", device, device.lastUpdated());
        });
        return expired;
    }

    /**
     * Records a successful push to a device.
     */
    public synchronized void pushSucceeded(Device target) {
        Device current = currentRegistration(target);
        if (current != null) {
            storage.put(key(current.user(), current.deviceId()), current.withPushSuccess(clock.instant()));
        }
    }

    /**
     * Records a failed push to a device; the device is kept.
     *
     * @param error short description without secrets
     */
    public synchronized void pushFailed(Device target, String error) {
        Device current = currentRegistration(target);
        if (current != null) {
            storage.put(key(current.user(), current.deviceId()), current.withPushError(clock.instant(), error));
        }
    }

    /**
     * Removes a device whose subscription no longer exists at the push service.
     */
    public synchronized void subscriptionGone(Device target) {
        Device current = currentRegistration(target);
        if (current != null) {
            storage.remove(key(current.user(), current.deviceId()));
            logger.debug("Removed {}, its subscription is gone", current);
        }
    }

    @Override
    public void added(User element) {
    }

    @Override
    public void removed(User element) {
        removeAll(element.getName());
    }

    @Override
    public void updated(User oldElement, User element) {
        // the user name is the registry key and cannot change
    }

    private @Nullable Device currentRegistration(Device target) {
        Device current = storage.get(key(target.user(), target.deviceId()));
        return current != null && current.endpoint().equals(target.endpoint()) ? current : null;
    }

    private void removeOtherDevicesWithEndpoint(String endpoint, String key) {
        getAllDevices().stream().filter(device -> device.endpoint().equals(endpoint))
                .filter(device -> !key(device.user(), device.deviceId()).equals(key)).forEach(device -> {
                    storage.remove(key(device.user(), device.deviceId()));
                    logger.debug("Removed {}, its endpoint was registered again", device);
                });
    }

    private static String key(String user, String deviceId) {
        return deviceId + KEY_SEPARATOR + user;
    }

    private static String validateDeviceId(@Nullable String deviceId) throws RegistrationException {
        if (deviceId == null || !DEVICE_ID_PATTERN.matcher(deviceId).matches()) {
            throw new RegistrationException(Reason.INVALID,
                    "deviceId must consist of 1 to 64 characters A-Z, a-z, 0-9, '.', '_', ':', '~' or '-'");
        }
        return deviceId;
    }

    private String validateEndpoint(@Nullable String endpoint, boolean allowHttp) throws RegistrationException {
        if (endpoint == null || endpoint.isBlank()) {
            throw new RegistrationException(Reason.INVALID, "endpoint is missing");
        }
        if (endpoint.length() > MAX_ENDPOINT_LENGTH) {
            throw new RegistrationException(Reason.INVALID,
                    "endpoint is longer than " + MAX_ENDPOINT_LENGTH + " characters");
        }
        try {
            endpointPolicy.checkSyntax(new URI(endpoint), allowHttp);
        } catch (URISyntaxException e) {
            throw new RegistrationException(Reason.INVALID, "endpoint is not a valid URL");
        } catch (EndpointNotAllowedException e) {
            throw new RegistrationException(Reason.INVALID,
                    Objects.requireNonNullElse(e.getMessage(), "endpoint is not allowed"));
        }
        return endpoint;
    }

    private static String validateP256dh(@Nullable String p256dh) throws RegistrationException {
        byte[] decoded = decodeKey("p256dh", p256dh);
        try {
            EcKeys.decodePublicKey(decoded);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new RegistrationException(Reason.INVALID, "p256dh is not an uncompressed P-256 public key");
        }
        return EcKeys.base64Url(decoded);
    }

    private static String validateAuth(@Nullable String auth) throws RegistrationException {
        byte[] decoded = decodeKey("auth", auth);
        if (decoded.length != WebPushEncryptor.AUTH_SECRET_LENGTH) {
            throw new RegistrationException(Reason.INVALID,
                    "auth must be " + WebPushEncryptor.AUTH_SECRET_LENGTH + " bytes");
        }
        return EcKeys.base64Url(decoded);
    }

    private static byte[] decodeKey(String name, @Nullable String value) throws RegistrationException {
        if (value == null || value.isEmpty()) {
            throw new RegistrationException(Reason.INVALID, name + " is missing");
        }
        if (value.length() > MAX_KEY_LENGTH) {
            throw new RegistrationException(Reason.INVALID, name + " is too long");
        }
        try {
            return EcKeys.fromBase64Url(value);
        } catch (IllegalArgumentException e) {
            throw new RegistrationException(Reason.INVALID, name + " is not valid base64url");
        }
    }

    private static String validateText(String name, @Nullable String value, int maxLength)
            throws RegistrationException {
        if (value == null) {
            return "";
        }
        String trimmed = value.strip();
        if (trimmed.length() > maxLength) {
            throw new RegistrationException(Reason.INVALID, name + " is longer than " + maxLength + " characters");
        }
        if (trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new RegistrationException(Reason.INVALID, name + " must not contain control characters");
        }
        return trimmed;
    }
}
