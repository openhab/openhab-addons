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
package org.openhab.binding.lutron.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.lutron.internal.handler.LeapBridgeHandler;
import org.openhab.binding.lutron.internal.protocol.leap.CommandType;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.lip.LutronOperation;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;

/**
 * Tests the LEAP requests that {@link OutputCommand} builds.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class OutputCommandTest {
    private final LeapBridgeHandler bridge = mock(LeapBridgeHandler.class);

    @Test
    void ccoStateIsSentAsCcoLevel() {
        assertEquals(Request.goToCCOLevel(1393, true), leap(TargetType.CCO, OutputCommand.ACTION_STATE, 100));
        assertEquals(Request.goToCCOLevel(1393, false), leap(TargetType.CCO, OutputCommand.ACTION_STATE, 0));
    }

    @Test
    void ccoPulseHasNoLeapRequest() {
        assertNull(leap(TargetType.CCO, OutputCommand.ACTION_PULSE, 0.5));
    }

    @Test
    // ACTION_STATE has the same LIP number as ACTION_ZONELEVEL, so the level query covers it
    void ccoStateQueryReadsTheZoneStatus() {
        assertEquals(Request.getZoneStatus(1393),
                leap(TargetType.CCO, LutronOperation.QUERY, OutputCommand.ACTION_STATE, null));
    }

    @Test
    void blindLiftAndTiltAreSentToTheZone() {
        assertEquals(Request.goToLevel(1393, 40), leap(TargetType.BLIND, OutputCommand.ACTION_LIFTLEVEL, 40));
        assertEquals(Request.goToTilt(1393, 75), leap(TargetType.BLIND, OutputCommand.ACTION_TILTLEVEL, 75));
        assertEquals(Request.zoneCommand(1393, CommandType.RAISE),
                leap(TargetType.BLIND, OutputCommand.ACTION_STARTRAISINGLIFT, null));
        assertEquals(Request.zoneCommand(1393, CommandType.LOWER),
                leap(TargetType.BLIND, OutputCommand.ACTION_STARTLOWERINGLIFT, null));
        assertEquals(Request.zoneCommand(1393, CommandType.STOP),
                leap(TargetType.BLIND, OutputCommand.ACTION_STOPLIFT, null));
    }

    @Test
    void blindTiltMovementHasNoLeapRequest() {
        assertNull(leap(TargetType.BLIND, OutputCommand.ACTION_STARTRAISINGTILT, null));
        assertNull(leap(TargetType.BLIND, OutputCommand.ACTION_STARTLOWERINGTILT, null));
        assertNull(leap(TargetType.BLIND, OutputCommand.ACTION_STOPTILT, null));
    }

    @Test
    void blindTiltQueryReadsTheZoneStatus() {
        assertEquals(Request.getZoneStatus(1393),
                leap(TargetType.BLIND, LutronOperation.QUERY, OutputCommand.ACTION_TILTLEVEL, null));
    }

    private @Nullable String leap(TargetType targetType, int action, @Nullable Number parameter) {
        return leap(targetType, LutronOperation.EXECUTE, action, parameter);
    }

    private @Nullable String leap(TargetType targetType, LutronOperation operation, int action,
            @Nullable Number parameter) {
        LeapCommand command = new OutputCommand(targetType, operation, 12, action, parameter, null, null)
                .leapCommand(bridge, 1393);
        return command == null ? null : command.toString();
    }
}
