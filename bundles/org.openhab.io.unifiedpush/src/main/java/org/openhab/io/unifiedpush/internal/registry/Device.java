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
import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.io.unifiedpush.internal.push.PushTarget;

/**
 * A registered device, as persisted in the device storage. The endpoint URL and the keys are secrets:
 * {@link #toString()} does not contain them.
 *
 * @param deviceId stable id chosen by the client, unique per user
 * @param user openHAB user name taken from the authentication context
 * @param endpoint push endpoint URL issued by the UnifiedPush distributor
 * @param p256dh client public key, base64url
 * @param auth client authentication secret, base64url
 * @param deviceName human readable device name, may be empty
 * @param platform free text platform / app identifier, may be empty
 * @param vapidKey VAPID public key the device registered with
 * @param created time of the first registration
 * @param lastUpdated time of the last registration
 * @param lastSuccess time of the last successful push, if any
 * @param lastErrorTime time of the last failed push, if any
 * @param lastError short description of the last failed push, if any
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record Device(String deviceId, String user, String endpoint, String p256dh, String auth, String deviceName,
        String platform, String vapidKey, Instant created, Instant lastUpdated, @Nullable Instant lastSuccess,
        @Nullable Instant lastErrorTime, @Nullable String lastError) {

    public PushTarget toPushTarget() {
        return new PushTarget(endpoint, p256dh, auth);
    }

    /**
     * Returns the origin ({@code scheme://host[:port]}) of the endpoint, the most that may be shown to users.
     */
    public String endpointOrigin() {
        try {
            URI uri = new URI(endpoint);
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), null, null, null).toString();
        } catch (URISyntaxException e) {
            return "";
        }
    }

    Device withPushSuccess(Instant time) {
        return new Device(deviceId, user, endpoint, p256dh, auth, deviceName, platform, vapidKey, created, lastUpdated,
                time, lastErrorTime, lastError);
    }

    Device withPushError(Instant time, String error) {
        return new Device(deviceId, user, endpoint, p256dh, auth, deviceName, platform, vapidKey, created, lastUpdated,
                lastSuccess, time, error);
    }

    @Override
    public String toString() {
        return "Device[deviceId=" + deviceId + ", user=" + user + ", endpoint=" + endpointOrigin() + ", deviceName="
                + deviceName + ", platform=" + platform + "]";
    }
}
