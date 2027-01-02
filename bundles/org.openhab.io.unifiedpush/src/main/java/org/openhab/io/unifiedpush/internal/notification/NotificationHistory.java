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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The recent notifications, kept in memory only: per user, and one list shared by broadcasts and log
 * notifications. Each list is bounded by a maximum size and a maximum age.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class NotificationHistory {

    public record Settings(int maxSize, Duration maxAge) {
    }

    private final Clock clock;
    private final Map<String, Deque<Notification>> perUser = new HashMap<>();
    private final Deque<Notification> broadcasts = new ArrayDeque<>();
    private Settings settings;

    public NotificationHistory(Settings settings) {
        this(Clock.systemUTC(), settings);
    }

    NotificationHistory(Clock clock, Settings settings) {
        this.clock = clock;
        this.settings = settings;
    }

    public synchronized void updateSettings(Settings settings) {
        this.settings = settings;
        Stream.concat(perUser.values().stream(), Stream.of(broadcasts)).forEach(this::prune);
        perUser.values().removeIf(Deque::isEmpty);
    }

    /**
     * Adds a notification to the list of its user or to the broadcasts.
     */
    public synchronized void add(Notification notification) {
        String user = notification.user();
        Deque<Notification> list = broadcasts;
        if (user != null) {
            Deque<Notification> own = perUser.get(user);
            if (own == null) {
                own = new ArrayDeque<>();
                perUser.put(user, own);
            }
            list = own;
        }
        list.addFirst(notification);
        prune(list);
        if (list.isEmpty() && user != null) {
            perUser.remove(user);
        }
    }

    /**
     * Returns the notifications of a user and the broadcasts, newest first.
     *
     * @param since if set, only entries created after this time
     * @param skip number of entries to skip
     * @param limit maximum number of entries
     */
    public synchronized List<Notification> get(String user, @Nullable Instant since, int skip, int limit) {
        Instant oldest = oldestAllowed();
        return visibleTo(user).filter(n -> n.created().isAfter(oldest))
                .filter(n -> since == null || n.created().isAfter(since))
                .sorted(Comparator.comparing(Notification::created).reversed()).skip(skip).limit(limit).toList();
    }

    /**
     * Returns a single notification visible to a user.
     */
    public synchronized @Nullable Notification get(String user, String id) {
        Instant oldest = oldestAllowed();
        return visibleTo(user).filter(n -> n.id().equals(id) && n.created().isAfter(oldest)).findFirst().orElse(null);
    }

    public synchronized void removeUser(String user) {
        perUser.remove(user);
    }

    private Stream<Notification> visibleTo(String user) {
        Deque<Notification> own = perUser.get(user);
        return Stream.concat(own != null ? new ArrayList<>(own).stream() : Stream.empty(), broadcasts.stream());
    }

    private void prune(Deque<Notification> list) {
        Instant oldest = oldestAllowed();
        while (!list.isEmpty() && (list.size() > settings.maxSize() || !list.getLast().created().isAfter(oldest))) {
            list.removeLast();
        }
    }

    private Instant oldestAllowed() {
        return clock.instant().minus(settings.maxAge());
    }
}
