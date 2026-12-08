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
package org.openhab.io.openhabcloud.internal.socketio;

import java.util.concurrent.ThreadLocalRandom;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Exponential reconnect delay with jitter, calculated in the same way as Socket.IO clients do.
 * <p>
 * Instances are not thread-safe.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
final class Backoff {

    private final long min;
    private final long max;
    private final double jitter;
    private int attempts;

    /**
     * @param min the delay before the first attempt in milliseconds, which is doubled with every further attempt
     * @param max the upper limit of the delay in milliseconds
     * @param jitter the fraction of the delay, between 0 and 1, by which it is randomly shortened or extended
     */
    Backoff(long min, long max, double jitter) {
        this.min = min;
        this.max = max;
        this.jitter = jitter;
    }

    /**
     * @return the delay before the next attempt in milliseconds
     */
    long nextDelay() {
        double delay = Math.min(min * Math.pow(2, attempts), max);
        if (delay < max) {
            attempts++;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double deviation = random.nextDouble() * jitter * delay;
        return (long) Math.min(random.nextBoolean() ? delay - deviation : delay + deviation, max);
    }

    void reset() {
        attempts = 0;
    }
}
