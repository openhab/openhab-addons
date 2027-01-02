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

import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.User;
import org.openhab.core.auth.UserRegistry;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.common.registry.RegistryChangeListener;
import org.openhab.core.config.core.ConfigParser;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.model.script.engine.action.ActionService;
import org.openhab.core.storage.StorageService;
import org.openhab.io.unifiedpush.UnifiedPushAction;
import org.openhab.io.unifiedpush.internal.crypto.EcKeys;
import org.openhab.io.unifiedpush.internal.crypto.VapidAuthorization;
import org.openhab.io.unifiedpush.internal.crypto.VapidKeyStorage;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor;
import org.openhab.io.unifiedpush.internal.notification.Notification;
import org.openhab.io.unifiedpush.internal.notification.Notification.Type;
import org.openhab.io.unifiedpush.internal.notification.NotificationHistory;
import org.openhab.io.unifiedpush.internal.notification.NotificationIds;
import org.openhab.io.unifiedpush.internal.notification.NotificationJson;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy.EndpointNotAllowedException;
import org.openhab.io.unifiedpush.internal.push.JettyPushTransport;
import org.openhab.io.unifiedpush.internal.push.PushMessage;
import org.openhab.io.unifiedpush.internal.push.PushMessage.Urgency;
import org.openhab.io.unifiedpush.internal.push.PushResult;
import org.openhab.io.unifiedpush.internal.push.PushResult.Outcome;
import org.openhab.io.unifiedpush.internal.push.WebPushSender;
import org.openhab.io.unifiedpush.internal.registry.Device;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistration;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistry;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException;
import org.openhab.io.unifiedpush.internal.registry.RegistrationException.Reason;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link UnifiedPushService} is the central component of the UnifiedPush add-on. It holds the add-on
 * configuration, the registered devices and the notification history, sends notifications to the devices and
 * provides the rule actions.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@Component(service = { UnifiedPushService.class,
        ActionService.class }, immediate = true, configurationPid = UnifiedPushService.CONFIG_PID, //
        property = Constants.SERVICE_PID + "=" + UnifiedPushService.CONFIG_PID)
@ConfigurableService(category = "io", label = "UnifiedPush Notifications", description_uri = UnifiedPushService.CONFIG_URI)
@NonNullByDefault
public class UnifiedPushService implements ActionService {

    static final String CONFIG_PID = "org.openhab.unifiedpush";
    static final String CONFIG_URI = "io:unifiedpush";
    private static final String VAPID_STORAGE_NAME = "org.openhab.io.unifiedpush.vapid";
    private static final String DEVICE_STORAGE_NAME = "org.openhab.io.unifiedpush.devices";
    private static final String THREAD_POOL_NAME = "unifiedpush";
    private static final String TEST_MESSAGE = "Test notification from openHAB";
    private static final Duration EXPIRY_INITIAL_DELAY = Duration.ofMinutes(5);
    private static final Duration EXPIRY_INTERVAL = Duration.ofDays(1);
    private static final int TOPIC_LENGTH = 32;

    private final Logger logger = LoggerFactory.getLogger(UnifiedPushService.class);

    private final VapidAuthorization vapidAuthorization;
    private final WebPushSender webPushSender;
    private final DeviceRegistry deviceRegistry;
    private final UserRegistry userRegistry;
    private final EndpointPolicy endpointPolicy = new EndpointPolicy();
    private final NotificationHistory history;
    private final RegistryChangeListener<User> historyUserListener;
    private final ScheduledFuture<?> expiryJob;
    private volatile UnifiedPushConfiguration config;

    @Activate
    public UnifiedPushService(final @Reference StorageService storageService,
            final @Reference HttpClientFactory httpClientFactory, final @Reference UserRegistry userRegistry,
            Map<String, @Nullable Object> configuration) {
        this.userRegistry = userRegistry;
        config = parseConfiguration(configuration);
        try {
            vapidAuthorization = new VapidAuthorization(
                    new VapidKeyStorage(storageService.getStorage(VAPID_STORAGE_NAME)).getOrCreateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot load or create the VAPID key pair", e);
        }
        webPushSender = new WebPushSender(new JettyPushTransport(httpClientFactory.getCommonHttpClient()),
                vapidAuthorization, ThreadPoolManager.getScheduledPool(THREAD_POOL_NAME), senderSettings(config));
        deviceRegistry = new DeviceRegistry(
                storageService.getStorage(DEVICE_STORAGE_NAME, Device.class.getClassLoader()),
                vapidAuthorization.getPublicKey(), registrySettings(config));
        history = new NotificationHistory(historySettings(config));
        historyUserListener = new RegistryChangeListener<>() {
            @Override
            public void added(User element) {
            }

            @Override
            public void removed(User element) {
                history.removeUser(element.getName());
            }

            @Override
            public void updated(User oldElement, User element) {
            }
        };
        userRegistry.addRegistryChangeListener(deviceRegistry);
        userRegistry.addRegistryChangeListener(historyUserListener);
        expiryJob = ThreadPoolManager.getScheduledPool(THREAD_POOL_NAME).scheduleWithFixedDelay(
                this::removeExpiredDevices, EXPIRY_INITIAL_DELAY.toMinutes(), EXPIRY_INTERVAL.toMinutes(),
                TimeUnit.MINUTES);
        UnifiedPushAction.setService(this);
        logger.debug("UnifiedPush service activated, VAPID public key: {}", vapidAuthorization.getPublicKey());
    }

    @Modified
    protected void modified(Map<String, @Nullable Object> configuration) {
        config = parseConfiguration(configuration);
        webPushSender.updateSettings(senderSettings(config));
        deviceRegistry.updateSettings(registrySettings(config));
        history.updateSettings(historySettings(config));
    }

    @Deactivate
    protected void deactivate() {
        UnifiedPushAction.unsetService(this);
        expiryJob.cancel(false);
        userRegistry.removeRegistryChangeListener(historyUserListener);
        userRegistry.removeRegistryChangeListener(deviceRegistry);
        webPushSender.dispose();
        logger.debug("UnifiedPush service deactivated");
    }

    @Override
    public String getActionClassName() {
        return UnifiedPushAction.class.getCanonicalName();
    }

    @Override
    public Class<?> getActionClass() {
        return UnifiedPushAction.class;
    }

    /**
     * Stores a notification in the history and pushes it to the devices of its user, or of all users for a
     * broadcast. Log notifications are only stored. Notifications for unknown users are dropped, so that the
     * history stays bounded. Returns immediately; the pushes are sent in the background.
     */
    public void dispatch(Notification notification) {
        String user = notification.user();
        if (user != null && userRegistry.get(user) == null) {
            logger.debug("Dropped notification for unknown user '{}'", user);
            return;
        }
        if (notification.type() == Type.HIDE && notification.referenceId() == null && notification.tag() == null) {
            logger.debug("Dropped hide command without reference id and tag");
            return;
        }
        history.add(notification);
        if (notification.type() == Type.LOG) {
            return;
        }

        List<Device> devices = user != null ? deviceRegistry.getDevices(user)
                : deviceRegistry.getAllDevices().stream().filter(device -> userRegistry.get(device.user()) != null)
                        .toList();
        if (devices.isEmpty()) {
            logger.debug("No devices registered for {}", user != null ? "user '" + user + "'" : "a broadcast");
            return;
        }
        int ttl = config.ttl;
        byte[] payload = NotificationJson.toPayload(notification, WebPushEncryptor.MAX_PLAINTEXT_LENGTH);
        Urgency urgency = urgency(notification);
        String topic = topic(notification.referenceId());
        for (Device device : devices) {
            send(device, new PushMessage(payload, ttl, urgency, topic)).thenAccept(result -> {
                if (result.outcome() == Outcome.PAYLOAD_TOO_LARGE) {
                    // the push service accepts less than a full record: retry once with half the size
                    byte[] smaller = NotificationJson.toPayload(notification, payload.length / 2);
                    send(device, new PushMessage(smaller, ttl, urgency, topic));
                }
            });
        }
    }

    public NotificationHistory getHistory() {
        return history;
    }

    /**
     * Notifications tagged as critical or alarm are sent with high urgency, so that push services and distributors
     * deliver them at once even when the device saves battery.
     */
    static Urgency urgency(Notification notification) {
        String tag = notification.tag();
        if (notification.type() == Type.NOTIFICATION && tag != null) {
            String lower = tag.toLowerCase(Locale.ROOT);
            if ("critical".equals(lower) || "alarm".equals(lower)) {
                return Urgency.HIGH;
            }
        }
        return Urgency.NORMAL;
    }

    /**
     * Derives the push topic from the reference id: the push service then replaces an undelivered older message
     * with the same reference id instead of delivering both.
     */
    static @Nullable String topic(@Nullable String referenceId) {
        if (referenceId == null) {
            return null;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(referenceId.getBytes(StandardCharsets.UTF_8));
            return EcKeys.base64Url(hash).substring(0, TOPIC_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is a mandatory algorithm of every Java SE implementation
            throw new IllegalStateException(e);
        }
    }

    /**
     * Removes the devices not seen for the configured number of days, if expiry is enabled.
     */
    void removeExpiredDevices() {
        int days = config.deviceExpiryDays;
        if (days <= 0) {
            return;
        }
        List<Device> removed = deviceRegistry.removeNotSeenFor(Duration.ofDays(days));
        if (!removed.isEmpty()) {
            logger.info("Removed {} UnifiedPush device(s) not seen for {} days", removed.size(), days);
        }
    }

    public DeviceRegistry getDeviceRegistry() {
        return deviceRegistry;
    }

    public String getVapidPublicKey() {
        return vapidAuthorization.getPublicKey();
    }

    /**
     * Registers a device of a user or updates its registration. Unless private endpoints are allowed, the endpoint
     * host is resolved and refused if it points into a local network, so that clients learn about a refused
     * endpoint at registration and not only when the first push fails. This blocks on DNS resolution.
     *
     * @throws RegistrationException if the registration is refused
     */
    public Device registerDevice(String user, DeviceRegistration registration) throws RegistrationException {
        UnifiedPushConfiguration current = config;
        String endpoint = registration.endpoint();
        if (endpoint != null && endpoint.length() <= DeviceRegistry.MAX_ENDPOINT_LENGTH) {
            try {
                endpointPolicy.check(new URI(endpoint), current.allowHttpEndpoints, current.allowPrivateEndpoints);
            } catch (URISyntaxException e) {
                // reported by the registry's validation
            } catch (EndpointNotAllowedException e) {
                throw new RegistrationException(Reason.INVALID,
                        Objects.requireNonNullElse(e.getMessage(), "endpoint is not allowed"));
            } catch (UnknownHostException e) {
                throw new RegistrationException(Reason.UNAVAILABLE, "endpoint host cannot be resolved right now");
            }
        }
        return deviceRegistry.register(user, registration);
    }

    /**
     * Sends a test notification to a device.
     *
     * @return the result; the future never completes exceptionally
     */
    public CompletableFuture<PushResult> sendTestNotification(Device device) {
        byte[] body = testNotification(Instant.now()).getBytes(StandardCharsets.UTF_8);
        return send(device, new PushMessage(body, config.ttl, Urgency.NORMAL, null));
    }

    static String testNotification(Instant now) {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "notification");
        payload.addProperty("message", TEST_MESSAGE);
        payload.addProperty("title", "openHAB");
        JsonObject notification = new JsonObject();
        notification.addProperty("_id", NotificationIds.newId(now));
        notification.addProperty("created", NotificationIds.formatCreated(now));
        notification.addProperty("message", TEST_MESSAGE);
        notification.add("payload", payload);
        return notification.toString();
    }

    /**
     * Sends a message to a device and records the result in the registry: a device whose subscription is gone
     * is removed, a failure is kept as last error.
     *
     * @return the result; the future never completes exceptionally
     */
    public CompletableFuture<PushResult> send(Device device, PushMessage message) {
        return webPushSender.send(device.toPushTarget(), message).thenApply(result -> {
            switch (result.outcome()) {
                case DELIVERED -> deviceRegistry.pushSucceeded(device);
                case SUBSCRIPTION_GONE -> deviceRegistry.subscriptionGone(device);
                default -> deviceRegistry.pushFailed(device, result.detail());
            }
            logger.debug("Push to {}: {} ({})", device, result.outcome(), result.detail());
            return result;
        });
    }

    private UnifiedPushConfiguration parseConfiguration(Map<String, @Nullable Object> configuration) {
        UnifiedPushConfiguration parsed = ConfigParser.configurationAs(configuration, UnifiedPushConfiguration.class);
        UnifiedPushConfiguration result = parsed != null ? parsed : new UnifiedPushConfiguration();
        logger.debug("Configuration: {}", result);
        return result;
    }

    private static WebPushSender.Settings senderSettings(UnifiedPushConfiguration config) {
        return new WebPushSender.Settings(config.vapidSubject, config.allowHttpEndpoints, config.allowPrivateEndpoints);
    }

    private static NotificationHistory.Settings historySettings(UnifiedPushConfiguration config) {
        return new NotificationHistory.Settings(config.historySize, Duration.ofDays(config.historyMaxAgeDays));
    }

    private static DeviceRegistry.Settings registrySettings(UnifiedPushConfiguration config) {
        return new DeviceRegistry.Settings(config.maxDevicesPerUser, config.allowHttpEndpoints);
    }
}
