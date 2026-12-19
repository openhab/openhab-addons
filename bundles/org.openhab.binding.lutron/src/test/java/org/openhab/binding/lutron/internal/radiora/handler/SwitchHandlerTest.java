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
package org.openhab.binding.lutron.internal.radiora.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.lutron.internal.LutronBindingConstants;
import org.openhab.binding.lutron.internal.radiora.protocol.LocalZoneChangeFeedback;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.State;

/**
 * Tests how the RadioRA {@link SwitchHandler} applies local zone change feedback.
 *
 * @author Peter J Wojciechowski - Initial contribution
 */
@NonNullByDefault
public class SwitchHandlerTest {
    private final ThingUID thingUid = new ThingUID("lutron", "switch", "test");
    private final ChannelUID channel = new ChannelUID(thingUid, LutronBindingConstants.CHANNEL_SWITCH);
    private final Thing thing = mock(Thing.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final SwitchHandler handler = new SwitchHandler(thing);

    @BeforeEach
    public void setUp() {
        when(thing.getUID()).thenReturn(thingUid);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("zoneNumber", 4)));
        handler.setCallback(callback);
        handler.initialize();
    }

    @Test
    public void changedLevelFeedbackIsIgnored() {
        // CHG is valid feedback for a dimmer, so a misread zone number can deliver it to a switch
        assertDoesNotThrow(() -> handler.handleFeedback(new LocalZoneChangeFeedback("LZC,04,CHG")));

        verify(callback, never()).stateUpdated(any(ChannelUID.class), any(State.class));
    }

    @Test
    public void onAndOffFeedbackSetTheSwitch() {
        handler.handleFeedback(new LocalZoneChangeFeedback("LZC,04,ON"));
        handler.handleFeedback(new LocalZoneChangeFeedback("LZC,04,OFF"));
        handler.handleFeedback(new LocalZoneChangeFeedback("LZC,05,ON"));

        verify(callback).stateUpdated(channel, OnOffType.ON);
        verify(callback).stateUpdated(channel, OnOffType.OFF);
        // Zone 5 belongs to another Thing
        verify(callback, times(2)).stateUpdated(any(ChannelUID.class), any(State.class));
    }
}
