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
package org.openhab.io.unifiedpush.internal.notification;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Identifiers and timestamps of notifications in the format used by openHAB Cloud, so that clients can parse
 * notifications of both sources with the same code.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public final class NotificationIds {

    private static final DateTimeFormatter CREATED_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(ZoneOffset.UTC);

    /** Random per process, like the machine/process part of a MongoDB ObjectId. */
    private static final byte[] PROCESS_PART = randomBytes(5);
    private static final AtomicInteger COUNTER = new AtomicInteger(ThreadLocalRandom.current().nextInt());

    private NotificationIds() {
    }

    /**
     * Creates a unique id in the format of a MongoDB ObjectId: 24 lowercase hex characters made of a 4-byte
     * timestamp in seconds, a 5-byte random process value and a 3-byte counter.
     */
    public static String newId(Instant created) {
        ByteBuffer id = ByteBuffer.allocate(12);
        id.putInt((int) created.getEpochSecond());
        id.put(PROCESS_PART);
        int counter = COUNTER.getAndIncrement();
        id.put((byte) (counter >> 16)).put((byte) (counter >> 8)).put((byte) counter);
        return HexFormat.of().formatHex(id.array());
    }

    /**
     * Formats a creation time as ISO 8601 in UTC with milliseconds, e.g. {@code 2026-11-25T10:02:00.000Z}.
     */
    public static String formatCreated(Instant created) {
        return CREATED_FORMAT.format(created);
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        ThreadLocalRandom.current().nextBytes(bytes);
        return bytes;
    }
}
