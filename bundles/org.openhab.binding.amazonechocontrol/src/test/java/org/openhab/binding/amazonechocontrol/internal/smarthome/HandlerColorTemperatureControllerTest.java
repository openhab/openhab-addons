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
package org.openhab.binding.amazonechocontrol.internal.smarthome;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.amazonechocontrol.internal.handler.SmartHomeDeviceHandler;
import org.openhab.binding.amazonechocontrol.internal.smarthome.InterfaceHandler.UpdateChannelResult;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;

import com.google.gson.JsonObject;

/**
 * Tests for {@link HandlerColorTemperatureController}.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class HandlerColorTemperatureControllerTest {
    @SuppressWarnings("null")
    private final SmartHomeDeviceHandler deviceHandler = mock(SmartHomeDeviceHandler.class);

    @Test
    @SuppressWarnings("null")
    void theColorTemperatureIsReportedInKelvin() {
        JsonObject state = new JsonObject();
        state.addProperty("name", "colorTemperatureInKelvin");
        state.addProperty("value", 6536);

        new HandlerColorTemperatureController(deviceHandler).updateChannels(HandlerColorTemperatureController.INTERFACE,
                List.of(state), new UpdateChannelResult());

        verify(deviceHandler).updateState("colorTemperatureInKelvin", new QuantityType<>(6536, Units.KELVIN));
    }
}
