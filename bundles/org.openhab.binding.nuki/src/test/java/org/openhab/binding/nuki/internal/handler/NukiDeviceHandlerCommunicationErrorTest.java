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
package org.openhab.binding.nuki.internal.handler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.nuki.internal.constants.NukiBindingConstants;
import org.openhab.binding.nuki.internal.constants.NukiLinkBuilder;
import org.openhab.binding.nuki.internal.dataexchange.NukiBaseResponse;
import org.openhab.binding.nuki.internal.dataexchange.NukiHttpClient;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.UnDefType;

/**
 * Tests that the state shown by a Nuki device is not claimed to be known after communication with it failed.
 *
 * @author Jan Vybíral - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
class NukiDeviceHandlerCommunicationErrorTest {

    private @Mock @NonNullByDefault({}) ThingHandlerCallback callback;

    /** Never used to make a request, only the state of it matters */
    private final NukiHttpClient client = new NukiHttpClient(new HttpClient(),
            new NukiLinkBuilder("localhost", 8080, "token", false), 1);

    private Thing createThing(ThingTypeUID type, String... channelIds) {
        ThingUID uid = new ThingUID(type, "device");
        List<Channel> channels = java.util.Arrays.stream(channelIds)
                .map(id -> ChannelBuilder.create(new ChannelUID(uid, id)).build()).toList();
        return ThingBuilder.create(type, uid)
                .withConfiguration(new Configuration(Map.of(NukiBindingConstants.PROPERTY_NUKI_ID, "12345")))
                .withChannels(channels).build();
    }

    private static ChannelUID channel(Thing thing, String id) {
        return new ChannelUID(thing.getUID(), id);
    }

    @Test
    void smartLockIsNotReportedUnlockedAfterCommunicationError() {
        Thing thing = createThing(NukiBindingConstants.THING_TYPE_SMARTLOCK,
                NukiBindingConstants.CHANNEL_SMARTLOCK_LOCK, NukiBindingConstants.CHANNEL_SMARTLOCK_STATE,
                NukiBindingConstants.CHANNEL_SMARTLOCK_DOOR_STATE);
        NukiSmartLockHandler handler = new NukiSmartLockHandler(thing, true);
        handler.setCallback(callback);

        assertFalse(handler.handleResponse(client, new NukiBaseResponse(408, "timeout"), null, null));

        ChannelUID lock = channel(thing, NukiBindingConstants.CHANNEL_SMARTLOCK_LOCK);
        verify(callback).stateUpdated(lock, UnDefType.UNDEF);
        verify(callback, never()).stateUpdated(eq(lock), eq(OnOffType.OFF));
        verify(callback).stateUpdated(channel(thing, NukiBindingConstants.CHANNEL_SMARTLOCK_STATE),
                new DecimalType(NukiBindingConstants.LOCK_STATES_UNDEFINED));
        verify(callback).stateUpdated(channel(thing, NukiBindingConstants.CHANNEL_SMARTLOCK_DOOR_STATE),
                new DecimalType(NukiBindingConstants.DOORSENSOR_STATES_UNKNOWN));
    }

    @Test
    void openerStateIsResetAfterCommunicationError() {
        Thing thing = createThing(NukiBindingConstants.THING_TYPE_OPENER, NukiBindingConstants.CHANNEL_OPENER_STATE);
        NukiOpenerHandler handler = new NukiOpenerHandler(thing, true);
        handler.setCallback(callback);

        assertFalse(handler.handleResponse(client, new NukiBaseResponse(408, "timeout"), null, null));

        verify(callback).stateUpdated(channel(thing, NukiBindingConstants.CHANNEL_OPENER_STATE),
                new DecimalType(NukiBindingConstants.OPENER_STATES_UNDEFINED));
    }

    @Test
    void openerDoesNotUpdateSmartLockChannels() {
        Thing thing = createThing(NukiBindingConstants.THING_TYPE_OPENER, NukiBindingConstants.CHANNEL_OPENER_STATE);
        NukiOpenerHandler handler = new NukiOpenerHandler(thing, true);
        handler.setCallback(callback);

        handler.handleResponse(client, new NukiBaseResponse(408, "timeout"), null, null);

        verify(callback, never()).stateUpdated(eq(channel(thing, NukiBindingConstants.CHANNEL_SMARTLOCK_LOCK)), any());
    }

    @Test
    void nothingIsReportedForResponseOfClosedClient() {
        Thing thing = createThing(NukiBindingConstants.THING_TYPE_SMARTLOCK,
                NukiBindingConstants.CHANNEL_SMARTLOCK_LOCK, NukiBindingConstants.CHANNEL_SMARTLOCK_STATE,
                NukiBindingConstants.CHANNEL_SMARTLOCK_DOOR_STATE);
        NukiSmartLockHandler handler = new NukiSmartLockHandler(thing, true);
        handler.setCallback(callback);
        client.close();

        assertFalse(handler.handleResponse(client, new NukiBaseResponse(408, "timeout"), null, null));

        verify(callback, never()).statusUpdated(any(), any());
        verify(callback, never()).stateUpdated(any(), any());
    }
}
