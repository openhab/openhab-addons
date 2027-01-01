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

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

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
    void commandThatTheConditionRefusesWaitsWithoutBlockingOthers() throws InterruptedException {
        OutputCommand early = output(LutronOperation.EXECUTE, 4, 10);
        OutputCommand late = output(LutronOperation.EXECUTE, 4, 20);
        OutputCommand other = output(LutronOperation.EXECUTE, 5, 30);
        queue.releaseOutputs(command -> Integer.valueOf(5).equals(command.getIntegrationId()));
        queue.add(early);
        queue.add(late);
        queue.add(other);

        assertEquals(new OutputEntry(other), queue.take());
        queue.releaseOutputs();
        queue.add(end);
        assertEquals(new OutputEntry(late), queue.take());
        assertEquals(new RequestEntry(end), queue.take());
    }

    @Test
    void commandsOnAReadyConnectionAreAllKept() throws InterruptedException {
        queue.releaseOutputs();
        OutputCommand on = output(LutronOperation.EXECUTE, 4, 100);
        OutputCommand off = output(LutronOperation.EXECUTE, 4, 0);
        queue.add(on);
        queue.add(off);

        assertEquals(new OutputEntry(on), queue.take());
        assertEquals(new OutputEntry(off), queue.take());
    }

    @Test
    void unsentCommandIsRetriedBeforeCommandsItDoesNotConflictWith() throws InterruptedException {
        queue.releaseOutputs();
        OutputCommand level = output(LutronOperation.EXECUTE, 4, 25);
        OutputCommand stop = stop(4);
        OutputCommand query = output(LutronOperation.QUERY, 4, null);
        OutputCommand otherDevice = output(LutronOperation.EXECUTE, 5, 75);
        queue.add(level);
        LeapSendQueue.Entry unsent = queue.take();
        queue.add(query);
        queue.add(otherDevice);
        assertEquals(new OutputEntry(query), queue.take());
        assertEquals(new OutputEntry(otherDevice), queue.take());
        queue.add(stop);

        queue.putBack(unsent);

        assertEquals(new OutputEntry(level), queue.take());
        assertEquals(new OutputEntry(stop), queue.take());
    }

    @Test
    void unsentCommandIsDroppedWhenANewerOneWaits() throws InterruptedException {
        queue.releaseOutputs();
        queue.add(output(LutronOperation.EXECUTE, 4, 25));
        LeapSendQueue.Entry unsent = queue.take();
        OutputCommand newer = output(LutronOperation.EXECUTE, 4, 75);
        queue.add(newer);

        queue.putBack(unsent);

        queue.add(end);
        assertEquals(new OutputEntry(newer), queue.take());
        assertEquals(new RequestEntry(end), queue.take());
    }

    @Test
    void unsentCommandIsDroppedWhenANewerOneWasTaken() throws InterruptedException {
        for (OutputCommand newer : List.of(output(LutronOperation.EXECUTE, 4, 75), stop(4))) {
            queue.releaseOutputs();
            queue.add(output(LutronOperation.EXECUTE, 4, 25));
            LeapSendQueue.Entry unsent = queue.take();
            queue.add(newer);
            assertEquals(new OutputEntry(newer), queue.take());

            queue.putBack(unsent);

            queue.add(end);
            assertEquals(new RequestEntry(end), queue.take());
        }
    }

    private OutputCommand stop(int device) {
        return new OutputCommand(TargetType.SHADE, LutronOperation.EXECUTE, device, OutputCommand.ACTION_STOP, 0, null,
                null);
    }

    private OutputCommand output(LutronOperation operation, int device, @Nullable Integer level) {
        return new OutputCommand(TargetType.DIMMER, operation, device, OutputCommand.ACTION_ZONELEVEL, level, null,
                null);
    }
}
