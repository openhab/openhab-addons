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
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.UserRegistry;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigParser;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.StorageService;
import org.openhab.io.unifiedpush.internal.crypto.VapidAuthorization;
import org.openhab.io.unifiedpush.internal.crypto.VapidKeyStorage;
import org.openhab.io.unifiedpush.internal.notification.NotificationIds;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy;
import org.openhab.io.unifiedpush.internal.push.EndpointPolicy.EndpointNotAllowedException;
import org.openhab.io.unifiedpush.internal.push.JettyPushTransport;
import org.openhab.io.unifiedpush.internal.push.PushMessage;
import org.openhab.io.unifiedpush.internal.push.PushMessage.Urgency;
import org.openhab.io.unifiedpush.internal.push.PushResult;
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
 * configuration and will send notifications to devices registered via UnifiedPush / WebPush.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@Component(service = UnifiedPushService.class, immediate = true, configurationPid = UnifiedPushService.CONFIG_PID, //
        property = Constants.SERVICE_PID + "=" + UnifiedPushService.CONFIG_PID)
@ConfigurableService(category = "io", label = "UnifiedPush Notifications", description_uri = UnifiedPushService.CONFIG_URI)
@NonNullByDefault
public class UnifiedPushService {

    static final String CONFIG_PID = "org.openhab.unifiedpush";
    static final String CONFIG_URI = "io:unifiedpush";
    private static final String VAPID_STORAGE_NAME = "org.openhab.io.unifiedpush.vapid";
    private static final String DEVICE_STORAGE_NAME = "org.openhab.io.unifiedpush.devices";
    private static final String THREAD_POOL_NAME = "unifiedpush";
    private static final String TEST_MESSAGE = "Test notification from openHAB";

    private final Logger logger = LoggerFactory.getLogger(UnifiedPushService.class);

    private final VapidAuthorization vapidAuthorization;
    private final WebPushSender webPushSender;
    private final DeviceRegistry deviceRegistry;
    private final UserRegistry userRegistry;
    private final EndpointPolicy endpointPolicy = new EndpointPolicy();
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
        userRegistry.addRegistryChangeListener(deviceRegistry);
        logger.debug("UnifiedPush service activated, VAPID public key: {}", vapidAuthorization.getPublicKey());
    }

    @Modified
    protected void modified(Map<String, @Nullable Object> configuration) {
        config = parseConfiguration(configuration);
        webPushSender.updateSettings(senderSettings(config));
        deviceRegistry.updateSettings(registrySettings(config));
    }

    @Deactivate
    protected void deactivate() {
        userRegistry.removeRegistryChangeListener(deviceRegistry);
        webPushSender.dispose();
        logger.debug("UnifiedPush service deactivated");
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
                throw new RegistrationException(Reason.INVALID, "endpoint host cannot be resolved");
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

    private static DeviceRegistry.Settings registrySettings(UnifiedPushConfiguration config) {
        return new DeviceRegistry.Settings(config.maxDevicesPerUser, config.allowHttpEndpoints);
    }
}
