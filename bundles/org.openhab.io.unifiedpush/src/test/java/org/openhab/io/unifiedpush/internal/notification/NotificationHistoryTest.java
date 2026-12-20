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
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link NotificationHistory}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class NotificationHistoryTest {

    private static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");

    private final Clock clock = mock(Clock.class);
    private final NotificationHistory history = new NotificationHistory(clock,
            new NotificationHistory.Settings(3, Duration.ofDays(30)));

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(T0);
    }

    private Notification add(@Nullable String user, String message, Instant created) {
        Notification notification = Notification.notification(created, user, message, null, null, null, null, null,
                null);
        history.add(notification);
        return notification;
    }

    private static List<String> messages(List<Notification> notifications) {
        return notifications.stream().map(Notification::message).toList();
    }

    @Test
    void userSeesOwnNotificationsAndBroadcastsNewestFirst() {
        add("alice", "a1", T0.minusSeconds(30));
        add(null, "b1", T0.minusSeconds(20));
        add("bob", "x1", T0.minusSeconds(15));
        add("alice", "a2", T0.minusSeconds(10));

        assertEquals(List.of("a2", "b1", "a1"), messages(history.get("alice", null, 0, 20)));
        assertEquals(List.of("x1", "b1"), messages(history.get("bob", null, 0, 20)));
        assertEquals(List.of("b1"), messages(history.get("carol", null, 0, 20)));
    }

    @Test
    void sinceSkipAndLimit() {
        add("alice", "a1", T0.minusSeconds(30));
        add("alice", "a2", T0.minusSeconds(20));
        add("alice", "a3", T0.minusSeconds(10));

        assertEquals(List.of("a3"), messages(history.get("alice", T0.minusSeconds(20), 0, 20)), "since is exclusive");
        assertEquals(List.of("a2"), messages(history.get("alice", null, 1, 1)));
    }

    @Test
    void sizeIsBoundedPerList() {
        for (int i = 1; i <= 5; i++) {
            add("alice", "a" + i, T0.minusSeconds(10 - i));
            add(null, "b" + i, T0.minusSeconds(10 - i));
        }

        assertEquals(List.of("a5", "b5", "a4", "b4", "a3", "b3"), messages(history.get("alice", null, 0, 20)));
    }

    @Test
    void oldEntriesExpire() {
        add("alice", "old", T0.minus(Duration.ofDays(29)));
        add("alice", "new", T0);

        when(clock.instant()).thenReturn(T0.plus(Duration.ofDays(2)));

        assertEquals(List.of("new"), messages(history.get("alice", null, 0, 20)));
    }

    @Test
    void singleEntryOnlyForAllowedUsers() {
        Notification own = add("alice", "a1", T0);
        Notification broadcast = add(null, "b1", T0);

        assertEquals(own, history.get("alice", own.id()));
        assertEquals(broadcast, history.get("bob", broadcast.id()));
        assertNull(history.get("bob", own.id()));
        assertNull(history.get("alice", "unknown"));
    }

    @Test
    void removedUserLosesHistory() {
        add("alice", "a1", T0);

        history.removeUser("alice");

        assertTrue(history.get("alice", null, 0, 20).isEmpty());
    }

    @Test
    void smallerSizeAppliesImmediately() {
        add("alice", "a1", T0.minusSeconds(2));
        add("alice", "a2", T0.minusSeconds(1));

        history.updateSettings(new NotificationHistory.Settings(1, Duration.ofDays(30)));

        assertEquals(List.of("a2"), messages(history.get("alice", null, 0, 20)));
    }
}
