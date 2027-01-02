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

import org.eclipse.jdt.annotation.Nullable;
import org.openhab.io.unifiedpush.internal.registry.DeviceRegistration;

/**
 * Request body of a device registration.
 *
 * @author Dominik Heidinger - Initial contribution
 */
public class RegistrationDTO {

    public @Nullable String deviceId;
    public @Nullable String endpoint;
    public @Nullable String p256dh;
    public @Nullable String auth;
    public @Nullable String deviceName;
    public @Nullable String platform;

    public DeviceRegistration toRegistration() {
        return new DeviceRegistration(deviceId, endpoint, p256dh, auth, deviceName, platform);
    }

    @Override
    public String toString() {
        return toRegistration().toString();
    }
}
