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
package org.openhab.binding.mielecloud.internal.webservice;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Limits how many REST requests the binding sends to the Miele cloud.
 * <p>
 * The cloud answers requests beyond its limit with HTTP 503 and publishes neither the limit nor a {@code Retry-After}
 * hint. It counts per public IP address, so one budget is shared by all bridges of the binding. At most
 * {@code limit} requests are granted within any window (one minute); after a 503 nothing is granted for a pause that
 * doubles with every further 503 and is reset by the next success.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public final class RequestBudget {
    public static final int DEFAULT_REQUESTS_PER_MINUTE = 5;

    private static final Duration FIRST_PAUSE = Duration.ofMinutes(1);
    private static final Duration MAXIMUM_PAUSE = Duration.ofMinutes(10);

    private final LongSupplier clock;
    private final long windowMillis;
    private final List<Long> granted = new ArrayList<>();

    private int limit;
    private long pausedUntil = Long.MIN_VALUE;
    private Duration lastPause = Duration.ZERO;

    /**
     * Creates a budget of {@code requestsPerMinute} requests per minute.
     */
    public RequestBudget(int requestsPerMinute) {
        // Monotonic, so that a correction of the system clock neither frees nor blocks slots.
        this(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), requestsPerMinute, Duration.ofMinutes(1));
    }

    /**
     * This constructor only exists for testing.
     */
    RequestBudget(LongSupplier clock, int limit, Duration window) {
        this.clock = clock;
        this.limit = Math.max(1, limit);
        this.windowMillis = window.toMillis();
    }

    /**
     * Creates a budget that never refuses a request. It still pauses after {@link #rateLimited()}.
     */
    public static RequestBudget unlimited() {
        return new RequestBudget(Integer.MAX_VALUE);
    }

    /**
     * Sets the number of requests granted per window. Values below 1 are raised to 1.
     */
    public synchronized void setLimit(int requestsPerMinute) {
        this.limit = Math.max(1, requestsPerMinute);
    }

    public synchronized int getLimit() {
        return limit;
    }

    /**
     * Takes a request from the budget if one is free right now.
     *
     * @return {@code true} if the request may be sent.
     */
    public synchronized boolean tryAcquire() {
        return grant(clock.getAsLong(), limit);
    }

    /**
     * Takes a request from the budget if one is free right now and {@code reserved} slots would still be free
     * afterwards. Requests that can wait use this, so that a command always finds a slot. A limit of 1 or less leaves
     * nothing to reserve and behaves like {@link #tryAcquire()}.
     *
     * @param reserved The number of slots to keep free for other requests.
     * @return {@code true} if the request may be sent.
     */
    public synchronized boolean tryAcquireKeepingFree(int reserved) {
        return grant(clock.getAsLong(), Math.max(1, limit - Math.max(0, reserved)));
    }

    /**
     * Takes a request from the budget, waiting up to {@code timeout} for one to become free.
     *
     * @return {@code true} if the request may be sent, {@code false} if no slot became free in time or the thread was
     *         interrupted.
     */
    public boolean acquire(Duration timeout) {
        long deadline = clock.getAsLong() + timeout.toMillis();
        while (true) {
            long wait;
            synchronized (this) {
                long now = clock.getAsLong();
                if (grant(now, limit)) {
                    return true;
                }
                wait = millisUntilFree(now, limit);
                if (now + wait > deadline) {
                    return false;
                }
            }
            try {
                Thread.sleep(Math.max(1, wait));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Gets the number of seconds until a request would be granted, rounded up. This is 0 if one is free now.
     */
    public synchronized long secondsUntilFree() {
        return (millisUntilFree(clock.getAsLong(), limit) + 999) / 1000;
    }

    /**
     * Gets the number of seconds until {@link #tryAcquireKeepingFree(int)} would grant a request, rounded up.
     */
    public synchronized long secondsUntilFreeKeeping(int reserved) {
        return (millisUntilFree(clock.getAsLong(), Math.max(1, limit - Math.max(0, reserved))) + 999) / 1000;
    }

    /**
     * Records that the cloud answered with HTTP 503 and pauses all requests. The first pause lasts one minute, each
     * further 503 after a pause has ended doubles it up to ten minutes. A 503 that arrives while a pause is running
     * (a request that was already on its way) does not lengthen it.
     *
     * @return The remaining pause.
     */
    public synchronized Duration rateLimited() {
        long now = clock.getAsLong();
        if (now < pausedUntil) {
            return Duration.ofMillis(pausedUntil - now);
        }
        lastPause = lastPause.isZero() ? FIRST_PAUSE : lastPause.multipliedBy(2);
        if (lastPause.compareTo(MAXIMUM_PAUSE) > 0) {
            lastPause = MAXIMUM_PAUSE;
        }
        pausedUntil = now + lastPause.toMillis();
        return lastPause;
    }

    /**
     * Records that the cloud answered a request successfully, which ends the escalation of the pause.
     */
    public synchronized void succeeded() {
        lastPause = Duration.ZERO;
    }

    private boolean grant(long now, int allowed) {
        if (now < pausedUntil) {
            return false;
        }
        purge(now);
        if (granted.size() < allowed) {
            granted.add(now);
            return true;
        }
        return false;
    }

    private void purge(long now) {
        while (!granted.isEmpty() && now - granted.get(0) >= windowMillis) {
            granted.remove(0);
        }
    }

    private long millisUntilFree(long now, int allowed) {
        long start = Math.max(now, pausedUntil);
        purge(start);
        long free = start;
        if (granted.size() >= allowed) {
            // the slot frees up when enough of the oldest grants have left the window
            free = Math.max(free, granted.get(granted.size() - allowed) + windowMillis);
        }
        return free - now;
    }
}
