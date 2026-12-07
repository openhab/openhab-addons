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
package org.openhab.binding.verisure.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.ImagePayload;
import org.openhab.binding.verisure.internal.dto.VerisureCamerasDTO;
import org.openhab.binding.verisure.internal.session.VerisureSession;
import org.openhab.binding.verisure.internal.session.VerisureSession.MutationResult;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests for {@link VerisureCameraThingHandler}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureCameraThingHandlerTest {

    @Test
    void deduplicatesImageDownloadsByMediaIdAndUpdatesRawType() {
        VerisureSession session = mock(VerisureSession.class);
        byte[] jpeg = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9 };
        when(session.downloadImage("https://m-api02.verisure.com/media/1.jpg"))
                .thenReturn(new ImagePayload(jpeg, "image/jpeg"));
        when(session.downloadImage("https://m-api02.verisure.com/media/2.jpg"))
                .thenReturn(new ImagePayload(jpeg, "image/jpeg"));

        Thing thing = mock(Thing.class);
        ThingUID uid = new ThingUID(THING_TYPE_CAMERA, "cam1");
        ThingUID bridgeUid = new ThingUID(THING_TYPE_BRIDGE, "b1");
        when(thing.getUID()).thenReturn(uid);
        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", "CAM4444")));
        when(thing.getProperties()).thenReturn(Map.of());

        Bridge bridge = mock(Bridge.class);
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        when(bridgeHandler.getSession()).thenReturn(session);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        when(callback.isChannelLinked(new ChannelUID(uid, CHANNEL_IMAGE))).thenReturn(true);

        VerisureCameraThingHandler handler = new VerisureCameraThingHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        VerisureCamerasDTO dto1 = createCameraDto("img-1", "https://m-api02.verisure.com/media/1.jpg", true);
        handler.update(dto1);
        handler.update(dto1); // same mediaId -> should NOT re-download

        verify(session, timeout(2000).times(1)).downloadImage("https://m-api02.verisure.com/media/1.jpg");
        verify(callback, timeout(2000).times(1)).stateUpdated(eq(new ChannelUID(uid, CHANNEL_IMAGE)),
                any(RawType.class));

        VerisureCamerasDTO dto2 = createCameraDto("img-2", "https://m-api02.verisure.com/media/2.jpg", true);
        handler.update(dto2);

        verify(session, timeout(2000).times(1)).downloadImage("https://m-api02.verisure.com/media/2.jpg");
        verify(callback, timeout(2000).times(1)).channelTriggered(eq(thing),
                eq(new ChannelUID(uid, CHANNEL_CAMERA_TRIGGER_CHANNEL)), eq("NEW_IMAGE"));

        handler.dispose();
    }

    @Test
    void captureImageRejectedWhenDisallowed() {
        VerisureSession session = mock(VerisureSession.class);
        VerisureCamerasDTO dto = createCameraDto("img-1", "https://m-api02.verisure.com/media/1.jpg", false);
        when(session.getVerisureThing("CAM4444", VerisureCamerasDTO.class)).thenReturn(dto);

        Thing thing = mock(Thing.class);
        ThingUID uid = new ThingUID(THING_TYPE_CAMERA, "cam1");
        ThingUID bridgeUid = new ThingUID(THING_TYPE_BRIDGE, "b1");
        when(thing.getUID()).thenReturn(uid);
        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", "CAM4444")));
        when(thing.getProperties()).thenReturn(Map.of());

        Bridge bridge = mock(Bridge.class);
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        when(bridgeHandler.getSession()).thenReturn(session);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        when(callback.isChannelLinked(new ChannelUID(uid, CHANNEL_IMAGE))).thenReturn(true);

        VerisureCameraThingHandler handler = new VerisureCameraThingHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        MutationResult result = handler.captureImage();
        assertFalse(result.success());
        assertTrue(result.message().contains("not allowed"));
        verify(callback).stateUpdated(eq(new ChannelUID(uid, CHANNEL_CAPTURE_IMAGE)), eq(OnOffType.OFF));

        handler.dispose();
    }

    @Test
    void skipsImageDownloadWhenImageChannelIsUnlinked() {
        VerisureSession session = mock(VerisureSession.class);

        Thing thing = mock(Thing.class);
        ThingUID uid = new ThingUID(THING_TYPE_CAMERA, "cam1");
        ThingUID bridgeUid = new ThingUID(THING_TYPE_BRIDGE, "b1");
        when(thing.getUID()).thenReturn(uid);
        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", "CAM4444")));
        when(thing.getProperties()).thenReturn(Map.of());

        Bridge bridge = mock(Bridge.class);
        VerisureBridgeHandler bridgeHandler = mock(VerisureBridgeHandler.class);
        when(bridgeHandler.getSession()).thenReturn(session);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(bridge.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        when(callback.isChannelLinked(any())).thenReturn(false);

        VerisureCameraThingHandler handler = new VerisureCameraThingHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        handler.update(createCameraDto("img-1", "https://m-api02.verisure.com/media/1.jpg", true));
        verify(session, never()).downloadImage(any());

        handler.dispose();
    }

    private static VerisureCamerasDTO createCameraDto(String mediaId, String url, boolean captureAllowed) {
        VerisureCamerasDTO dto = new VerisureCamerasDTO();
        dto.setDeviceId("CAM4444");
        dto.setRawDeviceLabel("CAM 4444");
        dto.setSiteId(BigDecimal.valueOf(12345));
        dto.setSiteName("Home");
        dto.setLocation("Living Room");
        dto.setImageCaptureAllowed(captureAllowed);
        dto.setImageCaptureAllowedByArmstate(captureAllowed);
        dto.setMediaId(mediaId);
        dto.setContentUrl(url);
        dto.setContentType("image/jpeg");
        dto.setCaptureTime("2026-12-07T15:00:00.000Z");
        return dto;
    }
}
