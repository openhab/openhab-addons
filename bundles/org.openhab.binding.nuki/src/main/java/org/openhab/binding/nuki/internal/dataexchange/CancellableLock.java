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
package org.openhab.binding.nuki.internal.dataexchange;

import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * A mutual exclusion lock which can be closed for good, cancelling its current holder and all threads waiting for it.
 * <p>
 * Threads are served in the order they started waiting, and waiting can be interrupted. {@link #close()} runs the
 * cancel action registered by the current holder (if any) so that the holder's work is aborted and the lock released.
 * Every {@link #acquire()}, including those already waiting, then fails with a {@link CancellationException} as soon
 * as the lock would have been handed to it.
 *
 * @author Jan Vybíral - Initial contribution
 */
@NonNullByDefault
class CancellableLock {

    private final ReentrantLock lock = new ReentrantLock(true);
    private volatile boolean closed;
    private volatile @Nullable Permit holder;

    /**
     * Waits for the lock. The returned {@link Permit} must be closed to release the lock, preferably by using
     * try-with-resources.
     *
     * @throws InterruptedException if interrupted while waiting
     * @throws CancellationException if the lock was closed before the lock was acquired
     */
    Permit acquire() throws InterruptedException {
        throwIfClosed();
        lock.lockInterruptibly();
        try {
            // closed while waiting for the previous holder
            throwIfClosed();
        } catch (CancellationException e) {
            lock.unlock();
            throw e;
        }
        Permit permit = new Permit();
        holder = permit;
        return permit;
    }

    /**
     * Rejects all future acquisitions and cancels the current holder and all threads waiting for the lock. Waiting
     * threads are not woken up by this call, they fail once the holder has released the lock, so the holder must
     * register a cancel action that makes it do so promptly.
     */
    void close() {
        closed = true;
        Permit permit = holder;
        if (permit != null) {
            permit.runCancelAction();
        }
    }

    boolean isClosed() {
        return closed;
    }

    private void throwIfClosed() {
        if (closed) {
            throw new CancellationException("Closed");
        }
    }

    /**
     * Proof of holding the {@link CancellableLock}. Must be closed by the thread that acquired it.
     */
    class Permit implements AutoCloseable {

        private volatile @Nullable Runnable cancelAction;

        private Permit() {
        }

        /**
         * Registers an action that aborts the work done while holding the lock. It is run by the thread that calls
         * {@link CancellableLock#close()}, so it must be thread safe and must not block.
         *
         * @throws CancellationException if the lock was already closed, in which case the action is not run
         */
        void onCancel(Runnable action) {
            // Registered before checking, and the lock is marked closed before the action is read, so that one of
            // the two always notices the other.
            cancelAction = action;
            throwIfClosed();
        }

        private void runCancelAction() {
            Runnable action = cancelAction;
            if (action != null) {
                action.run();
            }
        }

        @Override
        public void close() {
            holder = null;
            lock.unlock();
        }
    }
}
