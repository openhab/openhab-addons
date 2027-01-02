/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.ecotouch.internal;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests for {@link EcoTouchHandler} command validation.
 */
@NonNullByDefault
public class EcoTouchHandlerTest {

    private static final ThingUID THING_UID = new ThingUID(new ThingTypeUID("ecotouch", "geo"), "test");

    private @NonNullByDefault({}) EcoTouchConnector connector;
    private @NonNullByDefault({}) EcoTouchHandler handler;

    @BeforeEach
    public void setUp() {
        connector = mock(EcoTouchConnector.class);
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        Configuration config = new Configuration();
        config.put("ip", "127.0.0.1");
        config.put("username", "waterkotte");
        config.put("password", "waterkotte");
        when(thing.getConfiguration()).thenReturn(config);

        handler = new EcoTouchHandler(thing) {
            @Override
            protected EcoTouchConnector createConnector(String ip, String username, String password) {
                return connector;
            }
        };
        handler.setCallback(mock(ThingHandlerCallback.class));
        handler.initialize();
    }

    @Test
    public void testValidDisinfectionCommandsReachConnector() throws Exception {
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_hour"), new DecimalType(23));
        verify(connector).setValue("I505", 23);

        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_minute"), new DecimalType(59));
        verify(connector).setValue("I506", 59);

        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_max_duration"),
                new QuantityType<>(120, Units.MINUTE));
        verify(connector).setValue("I507", 2);

        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_program"), new DecimalType(1));
        verify(connector).setValue("I508", 1);
    }

    @Test
    public void testInvalidDisinfectionCommandsDoNotReachConnector() throws Exception {
        // Out-of-range integer values
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_hour"), new DecimalType(24));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_hour"), new DecimalType(-1));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_minute"), new DecimalType(60));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_max_duration"),
                new QuantityType<>(0, Units.HOUR));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_max_duration"),
                new QuantityType<>(13, Units.HOUR));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_program"), new DecimalType(3));

        // Fractional values must be rejected rather than truncated
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_start_hour"), new DecimalType(12.5));
        handler.handleCommand(new ChannelUID(THING_UID, "disinfection_max_duration"),
                new QuantityType<>(90, Units.MINUTE));

        verify(connector, never()).setValue(anyString(), anyInt());
    }
}
