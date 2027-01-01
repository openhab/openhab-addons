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
import org.openhab.binding.ecovacs.internal.EcovacsDynamicStateDescriptionProvider;
import org.openhab.binding.ecovacs.internal.api.EcovacsApiException;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.commands.GetBatteryInfoCommand;
import org.openhab.binding.ecovacs.internal.api.commands.GetWorkModeCommand;
import org.openhab.binding.ecovacs.internal.api.model.WorkMode;
import org.openhab.binding.ecovacs.internal.handler.EcovacsVacuumHandler.SettingSupport;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.thing.Thing;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class EcovacsVacuumHandlerTest {
    private final EcovacsVacuumHandler handler = new EcovacsVacuumHandler(mock(Thing.class),
            mock(TranslationProvider.class), mock(LocaleProvider.class),
            mock(EcovacsDynamicStateDescriptionProvider.class));

    @Test
    void settingIsSupportedIfDeviceAnswers() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenReturn(Optional.of(WorkMode.VACUUM));

        assertEquals(SettingSupport.SUPPORTED, handler.checkSettingSupport(device, new GetWorkModeCommand()));
    }

    @Test
    void settingIsUnsupportedIfDeviceRejects() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenReturn(Optional.empty());

        assertEquals(SettingSupport.UNSUPPORTED, handler.checkSettingSupport(device, new GetWorkModeCommand()));
    }

    @Test
    void settingIsUnsupportedIfOnlyTheQueryIsNotAnswered() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(timeout());
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenReturn(80);

        assertEquals(SettingSupport.UNSUPPORTED, handler.checkSettingSupport(device, new GetWorkModeCommand()));
    }

    @Test
    void settingSupportIsUnknownIfDeviceIsUnreachable() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(timeout());
        when(device.sendCommand(any(GetBatteryInfoCommand.class))).thenThrow(timeout());

        assertEquals(SettingSupport.UNKNOWN, handler.checkSettingSupport(device, new GetWorkModeCommand()));
    }

    @Test
    void settingSupportIsUnknownOnOtherFailures() throws Exception {
        EcovacsDevice device = mock(EcovacsDevice.class);
        when(device.sendCommand(any(GetWorkModeCommand.class))).thenThrow(new EcovacsApiException("HTTP status 500"));

        assertEquals(SettingSupport.UNKNOWN, handler.checkSettingSupport(device, new GetWorkModeCommand()));
        verify(device, never()).sendCommand(any(GetBatteryInfoCommand.class));
    }

    private static EcovacsApiException timeout() {
        return new EcovacsApiException(new TimeoutException("Total timeout 10000 ms elapsed"));
    }
}
