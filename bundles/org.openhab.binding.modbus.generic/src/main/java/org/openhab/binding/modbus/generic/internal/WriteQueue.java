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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Future;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Runs the writes of a Thing one after the other. Changing some bits of a register reads the register first; a write to
 * the same register in between would be undone.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
final class WriteQueue {

    /** Submits one Modbus request, or returns null if there is nothing to send. */
    interface Step {
        @Nullable
        Future<?> submit();
    }

    private final Deque<Step> waiting = new ArrayDeque<>();
    private @Nullable Future<?> running;
    private boolean closed;

    /** Returns true if the step was submitted or queued behind earlier writes. */
    synchronized boolean add(Step step) {
        if (closed) {
            return false;
        }
        waiting.addLast(step);
        Future<?> request = running;
        // the Future is done after the callback, so this is only true for a request that ended without one
        if (request == null || request.isDone()) {
            next();
        }
        return running != null;
    }

    /** Continues the running write with another request. */
    synchronized void proceed(Step step) {
        waiting.addFirst(step);
        next();
    }

    /** Starts the next write; to be called when the running one has succeeded or failed. */
    synchronized void next() {
        running = null;
        while (running == null && !closed && !waiting.isEmpty()) {
            running = waiting.removeFirst().submit();
        }
    }

    /** Drops all waiting writes; requests that are already submitted no longer start another one. */
    synchronized void close() {
        closed = true;
        waiting.clear();
    }
}
