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

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link NotificationIds}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class NotificationIdsTest {

    private static final Instant T0 = Instant.parse("2026-11-25T10:02:00Z");

    @Test
    void idHasObjectIdFormatWithTimestamp() {
        String id = NotificationIds.newId(T0);

        assertTrue(id.matches("[0-9a-f]{24}"), id);
        assertEquals(Long.toHexString(T0.getEpochSecond()), id.substring(0, 8));
    }

    @Test
    void idsAreUnique() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            ids.add(NotificationIds.newId(T0));
        }
        assertEquals(10_000, ids.size());
    }

    @Test
    void createdHasMilliseconds() {
        assertEquals("2026-11-25T10:02:00.000Z", NotificationIds.formatCreated(T0));
        assertEquals("2026-11-25T10:02:00.123Z", NotificationIds.formatCreated(T0.plusNanos(123_456_789)));
    }
}
