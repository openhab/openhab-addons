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
package org.openhab.binding.ecovacs.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetWorkModeCommand;
import org.openhab.binding.ecovacs.internal.api.model.WorkMode;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class SettingSupportCheckTest {

    @Test
    void supportedIfDeviceAnswers() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenReturn(Optional.of(WorkMode.VACUUM));

        assertEquals(SettingSupportCheck.Result.SUPPORTED, SettingSupportCheck.check(device, new GetWorkModeCommand()));
    }

    @Test
    void unsupportedIfDeviceRejects() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenReturn(Optional.empty());

        assertEquals(SettingSupportCheck.Result.UNSUPPORTED,
                SettingSupportCheck.check(device, new GetWorkModeCommand()));
    }

    @Test
    void unsupportedIfOnlyTheQueryIsNotAnswered() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(timeout());
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenReturn(80);

        assertEquals(SettingSupportCheck.Result.UNSUPPORTED,
                SettingSupportCheck.check(device, new GetWorkModeCommand()));
    }

    @Test
    void unknownIfDeviceIsUnreachable() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(timeout());
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenThrow(timeout());

        assertEquals(SettingSupportCheck.Result.UNKNOWN, SettingSupportCheck.check(device, new GetWorkModeCommand()));
    }

    @Test
    void unknownOnOtherFailures() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(new EcovacsApiException("HTTP status 500"));

        assertEquals(SettingSupportCheck.Result.UNKNOWN, SettingSupportCheck.check(device, new GetWorkModeCommand()));
        verify(device, never()).sendCommand(any(GetBatteryInfoCommand.class));
    }

    private static EcovacsApiException timeout() {
        return new EcovacsApiException(new TimeoutException("Total timeout 10000 ms elapsed"));
    }
}
