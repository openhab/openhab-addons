/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.roborock.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.roborock.internal.RoborockBindingConstants.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.type.ChannelTypeRegistry;

/**
 * Tests that responses to raw commands are published on the channel the command was sent through.
 *
 * @author Marcel Jansen - Initial contribution
 */
@NonNullByDefault({})
class RoborockVacuumHandlerRawResponseTest {

    private static final ThingUID THING_UID = new ThingUID(ROBOROCK_VACUUM, "test");
    private static final ChannelUID RPC = new ChannelUID(THING_UID, CHANNEL_RPC);
    private static final ChannelUID COMMAND = new ChannelUID(THING_UID, CHANNEL_COMMAND);

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private RoborockVacuumHandler handler;

    @BeforeEach
    void setUp() {
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        handler = new RoborockVacuumHandler(thing, mock(ChannelTypeRegistry.class),
                mock(RoborockStateDescriptionOptionProvider.class));
        handler.setCallback(callback);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"id\":12345,\"result\":[{\"volume\":70}]}", "{\"id\":12345,\"result\":[\"ok\"]}",
            "{\"id\":12345,\"result\":[]}",
            "{\"id\":12345,\"error\":{\"code\":-10007,\"message\":\"invalid status\"}}" })
    void responseIsPublishedOnceOnTheChannelOfTheCommand(String response) {
        handler.registerRawCommand(CHANNEL_RPC, 12345, System.currentTimeMillis());

        handler.dispatchNormalisedResponse(response);
        handler.dispatchNormalisedResponse(response);

        verify(callback, times(1)).stateUpdated(RPC, new StringType(response));
        verify(callback, never()).stateUpdated(eq(COMMAND), any());
    }

    @Test
    void outOfOrderResponsesAreMatchedByRequestId() {
        handler.registerRawCommand(CHANNEL_RPC, 11111, System.currentTimeMillis());
        handler.registerRawCommand(CHANNEL_COMMAND, 22222, System.currentTimeMillis());

        handler.dispatchNormalisedResponse("{\"id\":22222,\"result\":[2]}");
        handler.dispatchNormalisedResponse("{\"id\":11111,\"result\":[1]}");

        verify(callback).stateUpdated(COMMAND, new StringType("{\"id\":22222,\"result\":[2]}"));
        verify(callback).stateUpdated(RPC, new StringType("{\"id\":11111,\"result\":[1]}"));
    }

    @Test
    void responsesToOtherRequestsAreNotPublished() {
        handler.registerRawCommand(CHANNEL_RPC, 11111, System.currentTimeMillis());

        handler.dispatchNormalisedResponse("{\"id\":33333,\"result\":[1]}");

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void lateResponsesAreNotPublished() {
        handler.registerRawCommand(CHANNEL_RPC, 11111, System.currentTimeMillis() - MAP_REQUEST_CORRELATION_TIMEOUT_MS);

        handler.dispatchNormalisedResponse("{\"id\":11111,\"result\":[1]}");

        verify(callback, never()).stateUpdated(any(), any());
    }
}
