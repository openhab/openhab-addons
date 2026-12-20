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
package org.openhab.io.unifiedpush.internal.push;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A WebPush subscription of a device: the push endpoint and the keys the message is encrypted for.
 *
 * @param endpoint the push endpoint URL; a secret, anyone knowing it can push to the device
 * @param p256dh the device's ECDH public key, base64url encoded uncompressed P-256 point
 * @param auth the device's authentication secret, base64url encoded 16 bytes
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record PushTarget(String endpoint, String p256dh, String auth) {

    @Override
    public String toString() {
        // never expose the endpoint URL or keys (NF-4)
        return "PushTarget[***]";
    }
}
