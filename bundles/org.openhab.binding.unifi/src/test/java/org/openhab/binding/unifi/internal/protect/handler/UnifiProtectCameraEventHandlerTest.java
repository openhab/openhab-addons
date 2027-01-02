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
package org.openhab.binding.unifi.internal.protect.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.unifi.internal.protect.UnifiProtectBindingConstants.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.gson.JsonUtil;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.system.Event;
import org.openhab.binding.unifi.internal.protect.api.pub.dto.ObjectType;
import org.openhab.binding.unifi.internal.protect.api.pub.dto.events.CameraMotionEvent;
import org.openhab.binding.unifi.internal.protect.api.pub.dto.events.CameraSmartDetectZoneEvent;
import org.openhab.binding.unifi.internal.protect.api.pub.dto.events.EventType;
import org.openhab.binding.unifi.internal.protect.api.pub.dto.events.RingEvent;
import org.openhab.binding.unifi.internal.protect.handler.UnifiProtectAbstractDeviceHandler.WSEventType;
import org.openhab.binding.unifi.internal.protect.media.UnifiMediaService;
import org.openhab.binding.unifi.internal.protect.util.TranslationService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelKind;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.thing.type.ThingTypeRegistry;

/**
 * Tests that camera contact channel updates are decoupled from dynamic trigger channels in
 * {@link UnifiProtectCameraHandler}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class UnifiProtectCameraEventHandlerTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(THING_TYPE_NVR, "nvr");
    private static final ThingUID CAMERA_UID = new ThingUID(THING_TYPE_CAMERA, BRIDGE_UID, "camera1");

    private final UnifiMediaService mediaService = mock(UnifiMediaService.class);
    private final TranslationService translationService = mock(TranslationService.class);
    private final ThingTypeRegistry thingTypeRegistry = mock(ThingTypeRegistry.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

    private Channel createChannel(String channelId, @Nullable String itemType, ChannelKind kind) {
        ChannelUID uid = new ChannelUID(CAMERA_UID, channelId);
        ChannelBuilder cb = ChannelBuilder.create(uid, itemType)
                .withType(new ChannelTypeUID(CAMERA_UID.getBindingId(), channelId)).withKind(kind);
        return cb.build();
    }

    private UnifiProtectCameraHandler createHandler(List<Channel> channels) {
        Thing thing = ThingBuilder.create(THING_TYPE_CAMERA, CAMERA_UID).withBridge(BRIDGE_UID).withChannels(channels)
                .withConfiguration(new Configuration(Map.of("deviceId", "camera1", "enableWebRTC", false))).build();
        UnifiProtectCameraHandler handler = new UnifiProtectCameraHandler(thing, mediaService, translationService,
                thingTypeRegistry);
        handler.setCallback(callback);
        return handler;
    }

    @Test
    public void motionEventUpdatesContactChannelEvenWithoutTriggerChannel() {
        Channel motionContact = createChannel(CHANNEL_MOTION_CONTACT, "Contact", ChannelKind.STATE);
        UnifiProtectCameraHandler handler = createHandler(List.of(motionContact));

        CameraMotionEvent event = new CameraMotionEvent();
        event.type = EventType.CAMERA_MOTION;
        event.device = "camera1";

        handler.handleEvent(event, WSEventType.ADD);

        verify(callback).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_MOTION_CONTACT)), eq(OpenClosedType.OPEN));
        verify(callback, never()).channelTriggered(any(), any(), any());
    }

    @Test
    public void motionEventTriggersChannelWhenPresent() {
        Channel motionContact = createChannel(CHANNEL_MOTION_CONTACT, "Contact", ChannelKind.STATE);
        Channel motionStart = createChannel(CHANNEL_MOTION_START, null, ChannelKind.TRIGGER);
        UnifiProtectCameraHandler handler = createHandler(List.of(motionContact, motionStart));

        CameraMotionEvent event = new CameraMotionEvent();
        event.type = EventType.CAMERA_MOTION;
        event.device = "camera1";

        handler.handleEvent(event, WSEventType.ADD);

        verify(callback).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_MOTION_CONTACT)), eq(OpenClosedType.OPEN));
        verify(callback).channelTriggered(any(), eq(new ChannelUID(CAMERA_UID, CHANNEL_MOTION_START)), any());
    }

    @Test
    public void smartDetectZoneEventUpdatesContactChannelEvenWithoutTriggerChannel() {
        Channel smartDetectContact = createChannel(CHANNEL_SMART_DETECT_ZONE_CONTACT, "Contact", ChannelKind.STATE);
        UnifiProtectCameraHandler handler = createHandler(List.of(smartDetectContact));

        CameraSmartDetectZoneEvent event = new CameraSmartDetectZoneEvent();
        event.type = EventType.SMART_DETECT_ZONE;
        event.device = "camera1";
        event.smartDetectTypes = List.of(ObjectType.PERSON);

        handler.handleEvent(event, WSEventType.ADD);

        verify(callback).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_SMART_DETECT_ZONE_CONTACT)),
                eq(OpenClosedType.OPEN));
        verify(callback, never()).channelTriggered(any(), any(), any());
    }

    @Test
    public void ringEventUpdatesContactChannelEvenWithoutTriggerChannel() {
        Channel ringContact = createChannel(CHANNEL_RING_CONTACT, "Contact", ChannelKind.STATE);
        UnifiProtectCameraHandler handler = createHandler(List.of(ringContact));

        RingEvent event = new RingEvent();
        event.type = EventType.RING;
        event.device = "camera1";

        handler.handleEvent(event, WSEventType.ADD);

        verify(callback).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_RING_CONTACT)), eq(OpenClosedType.OPEN));
        verify(callback, never()).channelTriggered(any(), any(), any());
    }

    private static final String VEHICLE_EVENT = """
            {"camera":"camera1","id":"%s","type":"%s","start":1784985677286,"metadata":{
              "detectedThumbnails":[
                {"type":"person","clockBestWall":1784985680000,"attributes":{"objectType":"person"}},
                {"type":"face","clockBestWall":1784985680000,"attributes":{"matchedName":"Jane"}},
                {"type":"vehicle","name":"AB123","clockBestWall":1784985690000,"confidence":89,
                 "attributes":{"color":{"confidence":68,"val":"black"},"matchedName":"%s",
                  "namesTopK":["AB123","0.914204"],"zone":[1]}}],
              "linesStatus":{"1":{"level":85,"status":"leave",
                "person":{"crosslineA2B":0,"crosslineB2A":0},
                "vehicle":{"crosslineA2B":%d,"crosslineA2BAdd":1,"crosslineB2A":0}},
               "4":{"level":0,"status":"none"}}}}""";

    private static Event vehicleEvent(String id, String type, String plate, int crossings) {
        return Objects
                .requireNonNull(JsonUtil.fromJson(VEHICLE_EVENT.formatted(id, type, plate, crossings), Event.class));
    }

    @Test
    public void licensePlateIsPublishedOncePerDetection() {
        UnifiProtectCameraHandler handler = createHandler(
                List.of(createChannel(CHANNEL_LICENSE_PLATE, "String", ChannelKind.STATE)));

        handler.handleEventDetails("zone", vehicleEvent("zone", "smartDetectZone", "", 0));
        verify(callback, never()).stateUpdated(any(), any());

        handler.handleEventDetails("zone", vehicleEvent("zone", "smartDetectZone", "AB123", 0));
        handler.handleEventDetails("zone", vehicleEvent("zone", "smartDetectZone", "AB123", 0));
        handler.handleEventDetails("line", vehicleEvent("line", "smartDetectLine", "AB123", 0));

        verify(callback, times(1)).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_LICENSE_PLATE)),
                eq(new StringType("AB123")));
    }

    @Test
    public void recognizedFaceIsPublishedOncePerDetection() {
        UnifiProtectCameraHandler handler = createHandler(
                List.of(createChannel(CHANNEL_RECOGNIZED_FACE, "String", ChannelKind.STATE)));

        handler.handleEventDetails("zone", vehicleEvent("zone", "smartDetectZone", "AB123", 0));
        handler.handleEventDetails("zone", vehicleEvent("zone", "smartDetectZone", "AB123", 0));

        verify(callback, times(1)).stateUpdated(any(), any());
        verify(callback).stateUpdated(eq(new ChannelUID(CAMERA_UID, CHANNEL_RECOGNIZED_FACE)),
                eq(new StringType("Jane")));
    }

    @Test
    public void lineCrossingTriggersOncePerCrossing() {
        UnifiProtectCameraHandler handler = createHandler(
                List.of(createChannel(CHANNEL_SMART_DETECT_LINE_CROSSING, null, ChannelKind.TRIGGER)));

        handler.handleEventDetails("line", vehicleEvent("line", "smartDetectLine", "", 0));
        verify(callback, never()).channelTriggered(any(), any(), any());

        handler.handleEventDetails("line", vehicleEvent("line", "smartDetectLine", "", 1));
        handler.handleEventDetails("line", vehicleEvent("line", "smartDetectLine", "AB123", 1));
        verify(callback, times(1)).channelTriggered(any(),
                eq(new ChannelUID(CAMERA_UID, CHANNEL_SMART_DETECT_LINE_CROSSING)), eq("vehicle,A2B,1"));

        handler.handleEventDetails("line2", vehicleEvent("line2", "smartDetectLine", "", 1));
        verify(callback, times(2)).channelTriggered(any(), any(), eq("vehicle,A2B,1"));
    }
}
