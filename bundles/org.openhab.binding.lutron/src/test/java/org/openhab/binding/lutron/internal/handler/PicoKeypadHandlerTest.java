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
import static org.mockito.Mockito.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests the LEAP button mapping of {@link PicoKeypadHandler}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class PicoKeypadHandlerTest {

    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "bridge", "test");

    @Test
    public void leapButtonMapIsClearedWhenThePicoMovesToAnIpBridge() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("lutron", "pico"), new ThingUID("lutron", "pico", "test"))
                .withBridge(BRIDGE_UID).withConfiguration(new Configuration(Map.of("integrationId", 2))).build();
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        PicoKeypadHandler handler = new PicoKeypadHandler(thing);
        handler.setCallback(callback);

        when(bridge.getHandler()).thenReturn(mock(LeapBridgeHandler.class));
        handler.configureComponents("3BRL");
        assertNotNull(handler.leapButtonInverseMap);

        when(bridge.getHandler()).thenReturn(mock(IPBridgeHandler.class));
        handler.configureComponents("3BRL");
        assertNull(handler.leapButtonInverseMap);
    }
}
