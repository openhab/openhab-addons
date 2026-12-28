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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.binding.hue.internal.HueBindingConstants.*;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hue.internal.api.dto.clip2.Resource;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.link.ItemChannelLinkRegistry;
import org.openhab.core.types.UnDefType;

import com.google.gson.Gson;

/**
 * Tests for the initial state of the scene channel of {@link Clip2ThingHandler}.
 *
 * @author Aditya Nikam - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito is not designed with null type annotations in mind
class Clip2ThingHandlerSceneTest {

    private static final Gson GSON = new Gson();
    private static final String ROOM_ID = "room-id";
    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_ROOM, "test");
    private static final ChannelUID SCENE_CHANNEL_UID = new ChannelUID(THING_UID, CHANNEL_2_SCENE);

    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Thing thing = mock(Thing.class);
    private final Clip2ThingHandler handler = createHandler();

    private Clip2ThingHandler createHandler() {
        Channel sceneChannel = ChannelBuilder.create(SCENE_CHANNEL_UID).build();
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_ROOM);
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getProperties()).thenReturn(Map.of());
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of(PROPERTY_RESOURCE_ID, ROOM_ID)));
        when(thing.getChannel(CHANNEL_2_SCENE)).thenReturn(sceneChannel);
        when(thing.getChannel(SCENE_CHANNEL_UID)).thenReturn(sceneChannel);
        return new Clip2ThingHandler(thing, mock(Clip2StateDescriptionProvider.class), mock(ThingRegistry.class),
                mock(ItemChannelLinkRegistry.class));
    }

    @BeforeEach
    void setUp() {
        handler.setCallback(callback);
        handler.initialize();
    }

    private Resource scene(String name, String active) {
        return resource("scene", name, "\"status\":{\"active\":\"" + active + "\"}");
    }

    private Resource smartScene(String name, String state) {
        return resource("smart_scene", name, "\"state\":\"" + state + "\"");
    }

    private Resource resource(String type, String name, String state) {
        Resource resource = GSON.fromJson(
                "{\"type\":\"" + type + "\",\"id\":\"" + name + "\",\"metadata\":{\"name\":\"" + name
                        + "\"},\"group\":{\"rid\":\"" + ROOM_ID + "\",\"rtype\":\"room\"}," + state + "}",
                Resource.class);
        assertNotNull(resource);
        return resource;
    }

    @Test
    void testActiveSmartSceneIsShown() {
        handler.updateSceneContributors(List.of(scene("Relax", "inactive"), smartScene("Natural light", "active")));

        verify(callback).stateUpdated(SCENE_CHANNEL_UID, new StringType("Natural light"));
    }

    @Test
    void testActiveNormalSceneIsPreferredOverActiveSmartScene() {
        handler.updateSceneContributors(List.of(smartScene("Natural light", "active"), scene("Relax", "static")));

        verify(callback).stateUpdated(SCENE_CHANNEL_UID, new StringType("Relax"));
    }

    @Test
    void testNoActiveSceneIsUndefined() {
        handler.updateSceneContributors(List.of(scene("Relax", "inactive"), smartScene("Natural light", "inactive")));

        verify(callback).stateUpdated(SCENE_CHANNEL_UID, UnDefType.UNDEF);
        verify(callback, never()).stateUpdated(any(), any(StringType.class));
    }
}
