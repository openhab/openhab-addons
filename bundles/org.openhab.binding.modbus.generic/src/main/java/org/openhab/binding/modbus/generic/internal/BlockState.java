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
package org.openhab.binding.modbus.generic.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.generic.internal.BlockPlanner.Block;
import org.openhab.core.io.transport.modbus.PollTask;

/**
 * Poll state of a block; updated from Modbus callback threads.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
final class BlockState {
    /** Consecutive failures after which a block counts as not responding. */
    static final int FAILURES_BEFORE_FAILING = 3;

    /** Replaced on replan only to reflect a different automatic name. */
    volatile Block block;
    @Nullable
    PollTask task;
    int consecutiveFailures;
    /** The device answered the last request with "illegal data address". */
    boolean rejected;
    boolean answered;
    /** The Thing went OFFLINE since this block was last read. */
    boolean stale;

    BlockState(Block block) {
        this.block = block;
    }

    synchronized void success() {
        consecutiveFailures = 0;
        rejected = false;
        stale = false;
        answered = true;
    }

    synchronized void markStale() {
        stale = true;
    }

    synchronized boolean isStale() {
        return stale;
    }

    synchronized void failure(boolean illegalAddress) {
        rejected = illegalAddress;
        if (!illegalAddress) {
            consecutiveFailures++;
        }
    }

    synchronized boolean hasAnswered() {
        return answered;
    }

    synchronized boolean isFailing() {
        return rejected || consecutiveFailures >= FAILURES_BEFORE_FAILING;
    }
}
