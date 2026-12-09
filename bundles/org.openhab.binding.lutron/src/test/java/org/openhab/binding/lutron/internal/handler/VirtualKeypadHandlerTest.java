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
 * Tests the button labels of {@link VirtualKeypadHandler}.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
class VirtualKeypadHandlerTest {
    private static final ThingUID BRIDGE_UID = new ThingUID("lutron", "leapbridge", "test");

    @Test
    void programmedButtonsAreLabeledWithTheirScenes() {
        LeapBridgeHandler leapBridge = mock(LeapBridgeHandler.class);
        when(leapBridge.getSceneName(1)).thenReturn("Movie Time");
        VirtualKeypadHandler handler = createHandler(leapBridge);

        handler.configureComponents("Caseta");

        assertEquals("Movie Time", handler.buttonList.get(0).description());
        assertEquals("Virtual Button", handler.buttonList.get(1).description());
    }

    @Test
    void buttonsOnAnIpBridgeKeepTheirLabel() {
        VirtualKeypadHandler handler = createHandler(mock(IPBridgeHandler.class));

        handler.configureComponents("Other");

        assertEquals("Virtual Button", handler.buttonList.get(0).description());
    }

    private static VirtualKeypadHandler createHandler(LutronBridgeHandler bridgeHandler) {
        Thing thing = ThingBuilder
                .create(new ThingTypeUID("lutron", "virtualkeypad"), new ThingUID("lutron", "virtualkeypad", "test"))
                .withBridge(BRIDGE_UID).withConfiguration(new Configuration(Map.of("integrationId", 1))).build();
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        VirtualKeypadHandler handler = new VirtualKeypadHandler(thing);
        handler.setCallback(callback);
        return handler;
    }
}
