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
package org.openhab.binding.gowa.internal.api;

import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.gowa.internal.api.GoWAApiException.Kind;

/**
 * The {@link GoWASendRateLimiter} spaces out outgoing messages and honours a pause requested by the gateway.
 * WhatsApp may ban accounts that send in bursts, so sends are delayed to keep a minimum interval, and refused
 * while the gateway has asked the client to back off.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class GoWASendRateLimiter {

    /** Sleeps for the given number of nanoseconds. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    private final long minIntervalNanos;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;

    private long nextSendAt;
    private long blockedUntil;
    private boolean blocked;
    private boolean started;

    public GoWASendRateLimiter(long minIntervalSeconds) {
        this(minIntervalSeconds, System::nanoTime, nanos -> Thread.sleep(nanos / 1_000_000, (int) (nanos % 1_000_000)));
    }

    GoWASendRateLimiter(long minIntervalSeconds, LongSupplier nanoTime, Sleeper sleeper) {
        this.minIntervalNanos = Math.max(0, minIntervalSeconds) * 1_000_000_000L;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    /**
     * Waits until a message may be sent. Concurrent callers are served one after the other.
     *
     * @throws GoWAApiException of kind {@link Kind#PAUSED} while the gateway has asked to back off
     * @throws InterruptedException if interrupted while waiting
     */
    public synchronized void acquire() throws GoWAApiException, InterruptedException {
        long now = nanoTime.getAsLong();
        if (blocked) {
            long remaining = blockedUntil - now;
            if (remaining > 0) {
                throw new GoWAApiException(Kind.PAUSED, "The gateway asked to slow down, sending is paused for another "
                        + (remaining / 1_000_000_000L + 1) + " s");
            }
            blocked = false;
        }
        if (started) {
            long wait = nextSendAt - now;
            if (wait > 0) {
                sleeper.sleep(wait);
                now = nanoTime.getAsLong();
            }
        }
        started = true;
        nextSendAt = Math.max(now, nextSendAt) + minIntervalNanos;
    }

    /**
     * Refuses sends for the given time, e.g. after the gateway answered with HTTP 429.
     */
    public synchronized void blockFor(long seconds) {
        blockedUntil = nanoTime.getAsLong() + Math.max(0, seconds) * 1_000_000_000L;
        blocked = true;
    }
}
