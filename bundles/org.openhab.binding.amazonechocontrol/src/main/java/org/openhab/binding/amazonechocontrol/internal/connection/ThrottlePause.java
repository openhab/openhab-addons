/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.amazonechocontrol.internal.connection;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link ThrottlePause} tells when a request that Amazon has throttled may be sent again. It is not thread-safe.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
final class ThrottlePause {
    static final Duration LENGTH = Duration.ofMinutes(1);

    private final LongSupplier nanoClock;
    private boolean started;
    private long startedAtNanos;

    ThrottlePause(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    boolean isOver() {
        return !started || nanoClock.getAsLong() - startedAtNanos >= LENGTH.toNanos();
    }

    void start() {
        started = true;
        startedAtNanos = nanoClock.getAsLong();
    }
}
