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

import java.time.Instant;

import org.eclipse.jdt.annotation.Nullable;
import org.openhab.io.unifiedpush.internal.notification.NotificationIds;
import org.openhab.io.unifiedpush.internal.registry.Device;

/**
 * A registered device as returned by the REST API. Times are ISO 8601 in UTC with milliseconds, like the times of
 * notifications. The keys are never returned and the endpoint only as its
 * origin, because anyone knowing the full endpoint URL could send pushes to the device.
 *
 * @author Dominik Heidinger - Initial contribution
 */
public class DeviceDTO {

    public String deviceId;
    public String user;
    public String endpointOrigin;
    public String deviceName;
    public String platform;
    public String vapidKey;
    public String created;
    public String lastUpdated;
    public @Nullable String lastSuccess;
    public @Nullable String lastErrorTime;
    public @Nullable String lastError;

    public DeviceDTO(Device device) {
        deviceId = device.deviceId();
        user = device.user();
        endpointOrigin = device.endpointOrigin();
        deviceName = device.deviceName();
        platform = device.platform();
        vapidKey = device.vapidKey();
        created = NotificationIds.formatCreated(device.created());
        lastUpdated = NotificationIds.formatCreated(device.lastUpdated());
        lastSuccess = format(device.lastSuccess());
        lastErrorTime = format(device.lastErrorTime());
        lastError = device.lastError();
    }

    private static @Nullable String format(@Nullable Instant time) {
        return time != null ? NotificationIds.formatCreated(time) : null;
    }
}
