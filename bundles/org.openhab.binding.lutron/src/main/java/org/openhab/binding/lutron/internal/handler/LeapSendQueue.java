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
package org.openhab.binding.lutron.internal.handler;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.lutron.internal.protocol.LutronCommandNew;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.lip.LutronOperation;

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

    /**
     * @param action what the command changes, so a newer command with the same action makes this one obsolete
     */
    record OutputEntry(LutronCommandNew command, Object action) implements Entry {
        OutputEntry(OutputCommand command) {
            this(command, command.getAction());
        }

        OutputEntry(TunableLightCommand command) {
            this(command, command.getSetting());
        }

        boolean isReplacedBy(OutputEntry newer) {
            return target().equals(newer.target()) && action.equals(newer.action);
        }

        Target target() {
            return new Target(command.getIntegrationId(), command.getOperation());
        }
    }

    private record Target(@Nullable Integer integrationId, LutronOperation operation) {
    }

    private final List<Entry> entries = new LinkedList<>();
    private final Map<Target, OutputEntry> lastTaken = new HashMap<>();
    private Predicate<LutronCommandNew> sendable = command -> false;

    synchronized void add(LeapCommand request) {
        entries.add(new RequestEntry(request));
        notifyAll();
    }

    void add(OutputCommand command) {
        add(new OutputEntry(command));
    }

    void add(TunableLightCommand command) {
        add(new OutputEntry(command));
    }

    /**
     * Queues an output command. A held command replaces an earlier one for the same device, operation and action, so
     * an unreachable bridge cannot make the queue grow without limit.
     */
    private synchronized void add(OutputEntry newer) {
        if (!sendable.test(newer.command())) {
            entries.removeIf(entry -> entry instanceof OutputEntry output && output.isReplacedBy(newer));
        }
        entries.add(newer);
        notifyAll();
    }

    /**
     * Returns an entry that was taken but not sent to the head of the queue. An output command is dropped instead if a
     * newer one supersedes it, because the sender of a lost connection can return its command after the next connection
     * sent a newer one.
     */
    synchronized void putBack(Entry entry) {
        if (entry instanceof OutputEntry output && isSuperseded(output)) {
            return;
        }
        entries.add(0, entry);
        notifyAll();
    }

    private boolean isSuperseded(OutputEntry output) {
        // After a newer command was taken, even one with another action, a retry would reverse their order: a level
        // sent after a stop starts the shade again
        return !output.equals(lastTaken.get(output.target())) || entries.stream()
                .anyMatch(entry -> entry instanceof OutputEntry queued && output.isReplacedBy(queued));
    }

    /**
     * Removes the first entry that can be sent, and waits for one if necessary.
     */
    synchronized Entry take() throws InterruptedException {
        while (true) {
            Iterator<Entry> iterator = entries.iterator();
            while (iterator.hasNext()) {
                Entry entry = iterator.next();
                if (entry instanceof OutputEntry output) {
                    if (!sendable.test(output.command())) {
                        continue;
                    }
                    lastTaken.put(output.target(), output);
                }
                iterator.remove();
                return entry;
            }
            wait();
        }
    }

    synchronized void holdOutputs() {
        sendable = command -> false;
    }

    void releaseOutputs() {
        releaseOutputs(command -> true);
    }

    /**
     * Releases the output commands that the condition accepts, and holds the others. Call this again when the result of
     * the condition can change. The condition runs under the lock of this queue.
     */
    synchronized void releaseOutputs(Predicate<LutronCommandNew> sendable) {
        this.sendable = sendable;
        notifyAll();
    }

    synchronized void clear() {
        entries.clear();
        lastTaken.clear();
    }
}
