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
package org.openhab.binding.mercedesme.internal.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * {@link ManualScheduler} runs scheduled tasks only when a test advances its monotonic time. Only
 * {@code schedule(Runnable, long, TimeUnit)} and {@code ScheduledFuture.cancel} are supported.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class ManualScheduler {

    final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private final List<Runnable> scheduled = new ArrayList<>();
    // the not yet run and not cancelled tasks with their due time
    private final Map<Runnable, Long> pending = new LinkedHashMap<>();
    private long nanos;

    ManualScheduler() {
        when(executor.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            Runnable task = invocation.getArgument(0);
            long delay = invocation.<TimeUnit> getArgument(2).toNanos(invocation.<Long> getArgument(1));
            synchronized (this) {
                scheduled.add(task);
                pending.put(task, nanos + delay);
            }
            return mock(ScheduledFuture.class, call -> {
                synchronized (this) {
                    pending.remove(task);
                }
                return true;
            });
        });
    }

    synchronized long nanoTime() {
        return nanos;
    }

    /** Moves the time from due time to due time and runs every task that becomes due, in order. */
    void advance(Duration duration) {
        long target = nanoTime() + duration.toNanos();
        while (true) {
            Runnable next;
            synchronized (this) {
                Map.Entry<Runnable, Long> due = pending.entrySet().stream().filter(e -> e.getValue() <= target)
                        .min(Map.Entry.comparingByValue()).orElse(null);
                if (due == null) {
                    nanos = target;
                    return;
                }
                next = due.getKey();
                nanos = Math.max(nanos, due.getValue());
                pending.remove(next);
            }
            next.run();
        }
    }

    /** Every task ever scheduled in order, also cancelled ones: a test runs one that was already running. */
    synchronized List<Runnable> scheduledRunnables() {
        return List.copyOf(scheduled);
    }

    synchronized int pendingTasks() {
        return pending.size();
    }
}
