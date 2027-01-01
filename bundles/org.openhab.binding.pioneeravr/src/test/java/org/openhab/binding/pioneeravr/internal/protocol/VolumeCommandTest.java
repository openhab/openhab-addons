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
package org.openhab.binding.pioneeravr.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.pioneeravr.internal.protocol.avr.AvrCommand;
import org.openhab.binding.pioneeravr.internal.protocol.avr.CommandTypeNotSupportedException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;

/**
 * Tests volume commands with and without units.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class VolumeCommandTest {

    @Test
    void decibelQuantityAndDecimalSendTheSameCommand() throws CommandTypeNotSupportedException {
        StreamAvrConnection connection = mock(StreamAvrConnection.class, CALLS_REAL_METHODS);
        doReturn(true).when(connection).sendCommand(any(AvrCommand.class));

        assertTrue(connection.sendVolumeCommand(new QuantityType<>(-35.5, Units.DECIBEL), 1));
        assertTrue(connection.sendVolumeCommand(new DecimalType(-35.5), 1));

        ArgumentCaptor<AvrCommand> commands = ArgumentCaptor.forClass(AvrCommand.class);
        verify(connection, times(2)).sendCommand(commands.capture());
        assertEquals("090VL\r", commands.getAllValues().get(0).getCommand());
        assertEquals("090VL\r", commands.getAllValues().get(1).getCommand());
    }

    @Test
    void nonPositiveRatiosAndIncompatibleUnitsAreRejected() {
        StreamAvrConnection connection = mock(StreamAvrConnection.class, CALLS_REAL_METHODS);

        assertThrows(CommandTypeNotSupportedException.class,
                () -> connection.sendVolumeCommand(new QuantityType<>(0, Units.PERCENT), 1));
        assertThrows(CommandTypeNotSupportedException.class,
                () -> connection.sendVolumeCommand(new QuantityType<>(-1, Units.ONE), 1));
        assertThrows(CommandTypeNotSupportedException.class,
                () -> connection.sendVolumeCommand(new QuantityType<>(20, Units.WATT), 1));
        verify(connection, never()).sendCommand(any(AvrCommand.class));
    }
}
