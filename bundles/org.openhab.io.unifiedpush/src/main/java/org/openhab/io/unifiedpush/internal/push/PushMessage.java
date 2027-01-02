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

import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A WebPush message with its delivery options (RFC 8030 section 5).
 *
 * @param payload the plaintext to encrypt, at most
 *            {@link org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor#MAX_PLAINTEXT_LENGTH} bytes
 * @param ttl how long the push service keeps an undelivered message, in seconds
 * @param urgency the urgency of the message
 * @param topic optional topic; an undelivered message with the same topic is replaced by this one
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public record PushMessage(byte[] payload, int ttl, Urgency urgency, @Nullable String topic) {

    /** RFC 8030 section 5.4: at most 32 characters of the URL and filename safe base64 alphabet. */
    private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9_-]{1,32}");

    public PushMessage {
        if (ttl < 0) {
            throw new IllegalArgumentException("TTL must not be negative");
        }
        if (topic != null && !TOPIC.matcher(topic).matches()) {
            throw new IllegalArgumentException("Topic must be 1-32 base64url characters");
        }
    }

    /**
     * Urgency of a message (RFC 8030 section 5.3). Push services may delay messages of low urgency to save battery.
     */
    public enum Urgency {
        VERY_LOW("very-low"),
        LOW("low"),
        NORMAL("normal"),
        HIGH("high");

        private final String headerValue;

        Urgency(String headerValue) {
            this.headerValue = headerValue;
        }

        public String headerValue() {
            return headerValue;
        }
    }
}
