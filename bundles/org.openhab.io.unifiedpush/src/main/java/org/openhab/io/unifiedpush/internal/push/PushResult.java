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
 * The final result of sending a message to one device, after all retries.
 *
 * @param outcome what the caller has to do with the device
 * @param status the HTTP status of the push service's last response, or {@link #NO_STATUS} if there was none
 * @param detail a short description for logs and the device's last error; contains no endpoint URL or keys
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record PushResult(Outcome outcome, int status, String detail) {

    public static final int NO_STATUS = 0;

    public enum Outcome {
        /** The push service accepted the message. */
        DELIVERED,
        /** The subscription no longer exists (HTTP 404/410); the device must be removed (R-9). */
        SUBSCRIPTION_GONE,
        /** The push service rejected the payload as too large (HTTP 413); the caller may shrink it and retry. */
        PAYLOAD_TOO_LARGE,
        /** The message was not sent because the endpoint is not allowed or the subscription keys are invalid. */
        REJECTED,
        /** Sending failed, also after retries; the device is kept. */
        FAILED
    }

    public boolean isDelivered() {
        return outcome == Outcome.DELIVERED;
    }
}
