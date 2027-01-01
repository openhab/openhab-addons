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
package org.openhab.binding.hue.internal.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.hue.internal.HueBindingConstants.*;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hue.internal.api.dto.clip2.ResourceReference;
import org.openhab.binding.hue.internal.api.dto.clip2.Resources;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.ContentType;
import org.openhab.binding.hue.internal.api.serialization.InstantDeserializer;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.types.RefreshType;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Tests for the REFRESH handling of the motion area {@link Clip2ThingHandler}.
 *
 * @author Andrew Fiddian-Green - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito is not designed with null type annotations in mind
class Clip2ThingHandlerMotionAreaTest {

    private static final Gson GSON = new GsonBuilder().registerTypeAdapter(Instant.class, new InstantDeserializer())
            .create();
    private static final String AREA_ID = "b5a25bdc-4963-4a7d-b2fa-a415fa0f147f";
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_AREA, "motion-area");
    private static final ChannelUID ENABLED_UID = new ChannelUID(THING_UID, CHANNEL_2_MOTION_AREA_ENABLED);

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Clip2BridgeHandler bridgeHandler = mock(Clip2BridgeHandler.class);
    private final Bridge bridge = mock(Bridge.class);
    private final Thing thing = mock(Thing.class);
    private final Clip2ThingHandler handler;

    Clip2ThingHandlerMotionAreaTest() throws Exception {
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_AREA);
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getProperties()).thenReturn(Map.of());
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        Channel channel = mock(Channel.class);
        when(channel.getKind()).thenReturn(ChannelKind.STATE);
        when(thing.getChannel(any(ChannelUID.class))).thenReturn(channel);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        handler = new Clip2ThingHandler(thing, mock(Clip2StateDescriptionProvider.class), mock(ThingRegistry.class),
                mock(ItemChannelLinkRegistry.class)) {
            @Override
            protected @Nullable Bridge getBridge() {
                return bridge;
            }
        };
        handler.setCallback(callback);
        setField("resourceId", AREA_ID);
        setField("updatePropertiesDone", true);
        setField("updateDependenciesDone", true);
    }

    private void setField(String name, @Nullable Object value) throws Exception {
        Field field = Clip2ThingHandler.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(handler, value);
    }

    @Test
    void testRefreshPublishesEnabledStateOfOwnMotionAreaResource() throws Exception {
        Resources resources = GSON.fromJson(
                Files.readString(Path.of("src/test/resources/motion_area_configuration.json"), StandardCharsets.UTF_8),
                Resources.class);
        Objects.requireNonNull(resources).getResources().forEach(r -> r.setContentType(ContentType.FULL_STATE));
        when(bridgeHandler.getResources(any(ResourceReference.class))).thenReturn(resources);

        handler.handleCommand(ENABLED_UID, RefreshType.REFRESH);

        // the refresh runs on a 3 second delayed task, so allow a bounded wait for it
        verify(callback, timeout(10_000)).stateUpdated(eq(ENABLED_UID), eq(OnOffType.ON));
    }
}
