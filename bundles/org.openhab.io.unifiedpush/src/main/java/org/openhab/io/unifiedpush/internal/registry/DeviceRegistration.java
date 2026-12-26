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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A registration request as sent by a client. All values are untrusted and validated by the {@link DeviceRegistry}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record DeviceRegistration(@Nullable String deviceId, @Nullable String endpoint, @Nullable String p256dh,
        @Nullable String auth, @Nullable String deviceName, @Nullable String platform) {

    @Override
    public String toString() {
        // never expose the endpoint URL or keys
        return "DeviceRegistration[deviceId=" + deviceId + ", deviceName=" + deviceName + ", platform=" + platform
                + "]";
    }
}
