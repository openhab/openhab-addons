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
package org.openhab.binding.lutron.internal.handler;

import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;

/**
 * Queue of the requests for a LEAP bridge. Output commands are queued with their device ID, because only the device
 * list of the connection that sends them tells the zone. While that list is missing they are held, and the other
 * requests, among them the one for the device list, pass them.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class LeapSendQueue {

    sealed interface Entry permits RequestEntry, OutputEntry {
    }

    record RequestEntry(LeapCommand request) implements Entry {
    }

    record OutputEntry(OutputCommand command) implements Entry {
        boolean isReplacedBy(OutputCommand newer) {
            return Objects.equals(command.getIntegrationId(), newer.getIntegrationId())
                    && command.getOperation() == newer.getOperation() && command.getAction().equals(newer.getAction());
        }
    }

    private final List<Entry> entries = new LinkedList<>();
    private boolean outputsHeld = true;

    synchronized void add(LeapCommand request) {
        entries.add(new RequestEntry(request));
        notifyAll();
    }

    /**
     * Queues an output command. A held command replaces an earlier one for the same device, operation and action, so
     * an unreachable bridge cannot make the queue grow without limit.
     */
    synchronized void add(OutputCommand command) {
        if (outputsHeld) {
            entries.removeIf(entry -> entry instanceof OutputEntry output && output.isReplacedBy(command));
        }
        entries.add(new OutputEntry(command));
        notifyAll();
    }

    /**
     * Returns an entry that was taken but not sent to the head of the queue.
     */
    synchronized void putBack(Entry entry) {
        entries.add(0, entry);
        notifyAll();
    }

    /**
     * Removes the first entry that can be sent, and waits for one if necessary.
     */
    synchronized Entry take() throws InterruptedException {
        while (true) {
            Iterator<Entry> iterator = entries.iterator();
            while (iterator.hasNext()) {
                Entry entry = iterator.next();
                if (!outputsHeld || entry instanceof RequestEntry) {
                    iterator.remove();
                    return entry;
                }
            }
            wait();
        }
    }

    synchronized void holdOutputs() {
        outputsHeld = true;
    }

    synchronized void releaseOutputs() {
        outputsHeld = false;
        notifyAll();
    }

    synchronized void clear() {
        entries.clear();
    }
}
