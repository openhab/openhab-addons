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

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.lutron.internal.handler.LeapSendQueue.OutputEntry;
import org.openhab.binding.lutron.internal.handler.LeapSendQueue.RequestEntry;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.lip.LutronOperation;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;

/**
 * Tests the order and the limits of {@link LeapSendQueue}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
@Timeout(20)
class LeapSendQueueTest {
    private final LeapSendQueue queue = new LeapSendQueue();
    private final LeapCommand end = new LeapCommand("end");

    @Test
    void requestsPassHeldOutputCommands() throws InterruptedException {
        OutputCommand level = output(LutronOperation.EXECUTE, 4, 75);
        queue.add(level);
        queue.add(end);

        assertEquals(new RequestEntry(end), queue.take());
        queue.releaseOutputs();
        assertEquals(new OutputEntry(level), queue.take());
    }

    @Test
    void repeatedCommandsWhileHeldKeepOnlyTheLastPerDeviceAndOperation() throws InterruptedException {
        for (int i = 0; i < 1000; i++) {
            queue.add(output(LutronOperation.QUERY, 4, null));
            queue.add(output(LutronOperation.EXECUTE, 4, i % 100));
        }
        OutputCommand otherDevice = output(LutronOperation.EXECUTE, 5, 10);
        OutputCommand query = output(LutronOperation.QUERY, 4, null);
        OutputCommand level = output(LutronOperation.EXECUTE, 4, 30);
        queue.add(otherDevice);
        queue.add(query);
        queue.add(level);
        queue.add(end);
        queue.releaseOutputs();

        assertEquals(new OutputEntry(otherDevice), queue.take());
        assertEquals(new OutputEntry(query), queue.take());
        assertEquals(new OutputEntry(level), queue.take());
        assertEquals(new RequestEntry(end), queue.take());
    }

    @Test
    void commandsOnAReadyConnectionAreAllKept() throws InterruptedException {
        queue.releaseOutputs();
        OutputCommand on = output(LutronOperation.EXECUTE, 4, 100);
        OutputCommand off = output(LutronOperation.EXECUTE, 4, 0);
        queue.add(on);
        queue.add(off);

        LeapSendQueue.Entry first = queue.take();
        assertEquals(new OutputEntry(on), first);
        queue.putBack(first);
        assertEquals(new OutputEntry(on), queue.take());
        assertEquals(new OutputEntry(off), queue.take());
    }

    private OutputCommand output(LutronOperation operation, int device, @Nullable Integer level) {
        return new OutputCommand(TargetType.DIMMER, operation, device, OutputCommand.ACTION_ZONELEVEL, level, null,
                null);
    }
}
