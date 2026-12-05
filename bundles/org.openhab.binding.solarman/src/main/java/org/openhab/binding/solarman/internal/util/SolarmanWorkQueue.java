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
package org.openhab.binding.solarman.internal.util;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Serializes bounded commands and polling for one logger.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
public final class SolarmanWorkQueue implements AutoCloseable {
    private final ArrayBlockingQueue<Runnable> commands = new ArrayBlockingQueue<>(32);
    private final Consumer<Exception> errorHandler;
    private final ScheduledFuture<?> task;
    private final DebouncedTask writeRefresh;
    private final AtomicLong refreshRequests = new AtomicLong();
    private final LongSupplier nanoTime;
    private final long intervalNanos;
    private volatile boolean closed;
    private boolean busy;
    private long nextPoll;
    private long completedRefreshRequests;

    public SolarmanWorkQueue(ScheduledExecutorService scheduler, Runnable poll, int intervalSeconds,
            Consumer<Exception> errorHandler) {
        this(scheduler, poll, intervalSeconds, errorHandler, System::nanoTime);
    }

    SolarmanWorkQueue(ScheduledExecutorService scheduler, Runnable poll, int intervalSeconds,
            Consumer<Exception> errorHandler, LongSupplier nanoTime) {
        if (intervalSeconds < 1) {
            throw new IllegalArgumentException("Refresh interval must be positive");
        }
        this.errorHandler = errorHandler;
        this.nanoTime = nanoTime;
        intervalNanos = TimeUnit.SECONDS.toNanos(intervalSeconds);
        writeRefresh = new DebouncedTask(scheduler, this::requestRefresh, Duration.ofSeconds(2));
        task = scheduler.scheduleWithFixedDelay(() -> runCycle(poll), 250, 250, TimeUnit.MILLISECONDS);
    }

    public synchronized boolean submit(Runnable command) {
        return !closed && commands.offer(command);
    }

    public void requestRefresh() {
        refreshRequests.incrementAndGet();
    }

    private void runCycle(Runnable poll) {
        Optional<Runnable> command;
        synchronized (this) {
            if (closed || busy) {
                return;
            }
            command = Optional.ofNullable(commands.poll());
            busy = true;
        }
        try {
            if (command.isPresent()) {
                try {
                    command.orElseThrow().run();
                } catch (Exception e) {
                    if (!closed) {
                        errorHandler.accept(e);
                    }
                } finally {
                    synchronized (this) {
                        if (!closed) {
                            writeRefresh.trigger();
                        }
                    }
                }
            }
            pollIfDue(poll);
        } finally {
            synchronized (this) {
                busy = false;
            }
        }
    }

    private void pollIfDue(Runnable poll) {
        synchronized (this) {
            long requestedRefresh = refreshRequests.get();
            if (closed || requestedRefresh == completedRefreshRequests && nextPoll != 0
                    && nanoTime.getAsLong() - nextPoll < 0) {
                return;
            }
            completedRefreshRequests = requestedRefresh;
            nextPoll = nanoTime.getAsLong() + intervalNanos;
        }
        try {
            poll.run();
        } catch (Exception e) {
            if (!closed) {
                errorHandler.accept(e);
            }
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            commands.clear();
            writeRefresh.cancel();
        }
        task.cancel(true);
    }
}
