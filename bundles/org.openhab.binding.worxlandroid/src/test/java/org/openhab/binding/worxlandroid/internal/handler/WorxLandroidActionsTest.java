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
package org.openhab.binding.worxlandroid.internal.handler;

import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link WorxLandroidActions}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class WorxLandroidActionsTest {

    @Test
    void delegatesAllThingActionsToMowerHandler() {
        WorxLandroidMowerHandler handler = mock(WorxLandroidMowerHandler.class);
        WorxLandroidActions actions = new WorxLandroidActions();
        actions.setThingHandler(handler);

        WorxLandroidActions.startOneTimeSchedule(actions, 45, true);
        WorxLandroidActions.edgeCut(actions);
        WorxLandroidActions.resetBladeCounter(actions);
        WorxLandroidActions.resetBatteryCounter(actions);
        WorxLandroidActions.startFirmwareUpgrade(actions);
        WorxLandroidActions.setZone(actions, 2);
        WorxLandroidActions.setZoneCuttingHeight(actions, 1, 50);
        WorxLandroidActions.sendRawCommand(actions, "{\"cmd\":1}");

        verify(handler).startOneTimeSchedule(45, true);
        verify(handler).edgeCut();
        verify(handler).resetBladeCounter();
        verify(handler).resetBatteryCounter();
        verify(handler).startFirmwareUpgrade();
        verify(handler).setZone(2);
        verify(handler).setZoneCuttingHeight(1, 50);
        verify(handler).sendRawCommand("{\"cmd\":1}");
    }
}
