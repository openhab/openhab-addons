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
package org.openhab.binding.nuvo.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.nuvo.internal.NuvoStateDescriptionOptionProvider;
import org.openhab.binding.nuvo.internal.communication.NuvoConnector;
import org.openhab.binding.nuvo.internal.communication.NuvoEnum;
import org.openhab.binding.nuvo.internal.communication.NuvoIpConnector;
import org.openhab.binding.nuvo.internal.configuration.NuvoBindingConfiguration;
import org.openhab.binding.nuvo.internal.dto.NuvoMenu;
import org.openhab.core.io.transport.serial.SerialPortManager;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for {@link NuvoHandler}
 *
 * @author Abd Alrahman Qaroot - Initial contribution
 */
@NonNullByDefault
public class NuvoHandlerTest {

    private static final ThingUID THING_UID = new ThingUID("nuvo", "amplifier", "test");
    private static final ChannelUID BUTTON_PRESS = new ChannelUID(THING_UID, "source2#button_press");

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private NuvoConnector connector = new NuvoIpConnector();

    @BeforeEach
    public void setUp() throws ReflectiveOperationException {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(callback.isChannelLinked(any())).thenReturn(true);

        NuvoHandler handler = new NuvoHandler(thing, mock(NuvoStateDescriptionOptionProvider.class),
                mock(SerialPortManager.class), mock(HttpClient.class), mock(NuvoBindingConfiguration.class));
        handler.setCallback(callback);

        NuvoMenu.Source.TopMenu topMenu = new NuvoMenu.Source.TopMenu();
        topMenu.setText("Radio");
        topMenu.getItems().add("Jazz");
        NuvoMenu.Source source = new NuvoMenu.Source();
        source.getTopMenu().add(topMenu);
        NuvoMenu menu = (NuvoMenu) readField(handler, "nuvoMenus");
        menu.getSource().addAll(List.of(new NuvoMenu.Source(), source));

        @SuppressWarnings("unchecked")
        Map<NuvoEnum, Integer> nuvoNetSrcMap = (Map<NuvoEnum, Integer>) readField(handler, "nuvoNetSrcMap");
        nuvoNetSrcMap.put(NuvoEnum.SOURCE2, 2);

        connector = (NuvoConnector) readField(handler, "connector");
        connector.setAnyOhNuvoNet(true);
        connector.addEventListener(handler);
    }

    @ParameterizedTest
    @ValueSource(strings = { //
            "#Z2S2BUTTON2,1,0xFFFFFFFF,4294905853,0", //
            "#Z2S2BUTTON2,1,0xFFFFFFFF,2,0", //
            "#Z2S2BUTTON2,1,0xFFFFFFFF,0,0", //
            "#Z2S2BUTTON2,1,0xFFFFFFFF,,0", //
            "#Z2S2BUTTON2,1,0xFFFFFFFF,,", //
            "#Z2S2BUTTON2,1,0xFFFFFFFF", //
            "#Z2S2BUTTON2,1", //
            "#Z2S2BUTTON2", //
            "#Z2S2BUTTON", //
            "#Z21S2BUTTON2,1,0xFFFFFFFF,1,0", //
            "#Z0S2BUTTON2,1,0xFFFFFFFF,1,0", //
            "#Z2S7BUTTON2,1,0xFFFFFFFF,1,0", //
            "#Z2S0BUTTON2,1,0,0,0", //
            "#Z2S2BUTTON2,1,0x0000000B,4294905853,0", //
            "#Z2S2BUTTON2,1,0x0000000B,2,0", //
            "#Z2S2BUTTON2,1,0x0000000B,0,0", //
            "#Z2S2BUTTON2,1,0x0000000C,1,0", //
            "#Z2S2BUTTON2,1,0x0000000A,1,0", //
            "#Z2S2BUTTON2,1,0xFFFF003D,1,0" })
    public void invalidMenuSelectionIsIgnored(String message) {
        assertDoesNotThrow(() -> receive(message));
        verify(callback, never()).stateUpdated(eq(BUTTON_PRESS), any());

        receive("#Z2S2BUTTON2,1,0xFFFFFFFF,1,0");
        verify(callback).stateUpdated(BUTTON_PRESS, new StringType("Radio"));
    }

    @Test
    public void subMenuSelectionUpdatesButtonPressChannel() {
        receive("#Z2S2BUTTON2,1,0x0000000B,1,0");
        verify(callback).stateUpdated(BUTTON_PRESS, new StringType("Radio|Jazz"));
    }

    private void receive(String message) {
        connector.handleIncomingMessage(message.getBytes(StandardCharsets.UTF_8));
    }

    private static Object readField(NuvoHandler handler, String name) throws ReflectiveOperationException {
        Field field = NuvoHandler.class.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(handler);
        if (value == null) {
            throw new IllegalStateException(name);
        }
        return value;
    }
}
