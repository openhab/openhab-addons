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

package org.openhab.binding.ring.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ring.RingBindingConstants.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.ring.internal.RingVideoServlet;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.StringType;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.State;

/**
 * @author Paul Smedley - Initial contribution
 * @author Leo Siepel - Cover recording URL and storage configuration
 */

@ExtendWith(MockitoExtension.class)
public class AccountHandlerTest {

    @Mock
    private Bridge bridge;
    @Mock
    private NetworkAddressService networkAddressService;
    @Mock
    private RingVideoServlet ringVideoServlet;
    @Mock
    private HttpClient httpClient;

    @Mock
    private ThingHandlerCallback callback;

    private AccountHandler accountHandler;

    @BeforeEach
    public void setUp() {
        accountHandler = new AccountHandler(bridge, networkAddressService, ringVideoServlet, 9080, 9443, httpClient);
        accountHandler.setCallback(callback);
    }

    @Test
    void localRecordingUrlDefaultsToHttpAndEncodesTheFilename() {
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("192.0.2.10");

        assertEquals("http://192.0.2.10:9080/ring/video/recording%2B01.mp4",
                accountHandler.getLocalVideoUrl("recording+01.mp4"));
    }

    @Test
    void localRecordingUrlUsesHttpsWhenConfigured() throws IOException {
        ThingUID uid = new ThingUID("ring", "account", "recording-url-https-test");
        when(bridge.getUID()).thenReturn(uid);
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("hardwareId", "test", "useHttpsForVideoUrls", true)));
        when(ringVideoServlet.addVideoStoragePath(uid, "")).thenReturn(Path.of("recordings"));
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("192.0.2.10");

        accountHandler.initialize();

        assertEquals("https://192.0.2.10:9443/ring/video/recording.mp4",
                accountHandler.getLocalVideoUrl("recording.mp4"));
    }

    @Test
    void localRecordingUrlFallsBackToHttpsWhenHttpIsUnavailable() {
        AccountHandler handler = new AccountHandler(bridge, networkAddressService, ringVideoServlet, -1, 9443,
                httpClient);
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("192.0.2.10");

        assertEquals("https://192.0.2.10:9443/ring/video/recording.mp4", handler.getLocalVideoUrl("recording.mp4"));
    }

    @Test
    void localRecordingUrlIsRelativeWithoutEitherPort() {
        AccountHandler handler = new AccountHandler(bridge, networkAddressService, ringVideoServlet, -1, -1,
                httpClient);
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("192.0.2.10");

        assertEquals("/ring/video/recording.mp4", handler.getLocalVideoUrl("recording.mp4"));
    }

    @Test
    void rejectedRecordingDirectoryStopsAccountInitialization() throws IOException {
        ThingUID uid = new ThingUID("ring", "account", "invalid-storage-test");
        when(bridge.getUID()).thenReturn(uid);
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("username", "test", "videoStoragePath", "public-recordings")));
        when(ringVideoServlet.addVideoStoragePath(uid, "public-recordings")).thenThrow(new IOException());

        accountHandler.initialize();
        accountHandler.doLogin("username", "password", "");

        verify(callback).statusUpdated(bridge, new ThingStatusInfo(ThingStatus.OFFLINE,
                ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.config-error.video-storage"));
        verifyNoInteractions(httpClient);
    }

    @Test
    public void testHandlePushEvent_ParsesMotionAndUpdatesChannels() {
        when(bridge.getUID()).thenReturn(new ThingUID("ring", "account", "test_account"));
        String fcmDataPayload = """
                {
                  "device": {
                    "e2ee_enabled": false,
                    "e2ee_cem": 1,
                    "id": 27802331,
                    "kind": "stickup_cam_lunar",
                    "name": "Henley Side"
                  },
                  "event": {
                    "ding": {
                      "id": "7653728126335728347",
                      "created_at": "2026-06-21T06:14:08Z",
                      "subtype": "human",
                      "detection_type": "human"
                    }
                  },
                  "location": {
                    "id": "r1fdhm-rp72-0"
                  }
                }
                """;

        String fcmAndroidConfig = """
                {
                  "group_key": "r1fdhm-rp72-0",
                  "category": "com.ring.pn.live-event.motion",
                  "channel": "motion_channel_notification27802331",
                  "body": "There is a Person at your Henley Side"
                }
                """;

        accountHandler.handlePushEvent(fcmDataPayload, fcmAndroidConfig, null);

        // Verify the callback received the correct channel and state updates (2 arguments only)
        verify(callback).stateUpdated(eq(new ChannelUID(bridge.getUID(), CHANNEL_EVENT_KIND)),
                eq(new StringType("motion")));
        verify(callback).stateUpdated(eq(new ChannelUID(bridge.getUID(), CHANNEL_EVENT_DOORBOT_ID)),
                eq(new StringType("27802331")));
        verify(callback).stateUpdated(eq(new ChannelUID(bridge.getUID(), CHANNEL_EVENT_DOORBOT_DESCRIPTION)),
                eq(new StringType("Henley Side")));
        verify(callback).stateUpdated(eq(new ChannelUID(bridge.getUID(), CHANNEL_EVENT_EXTENDED_DESCRIPTION)),
                eq(new StringType("There is a Person at your Henley Side")));
    }

    @Test
    public void testHandlePushEvent_IgnoresDuplicates() {
        when(bridge.getUID()).thenReturn(new ThingUID("ring", "account", "test_account"));
        String fcmDataPayload = "{\"device\":{\"id\":123},\"event\":{\"ding\":{\"id\":\"999\"}}}";

        accountHandler.handlePushEvent(fcmDataPayload, "", null);
        accountHandler.handlePushEvent(fcmDataPayload, "", null);

        // Ensure the callback was only triggered once for the KIND channel
        verify(callback, org.mockito.Mockito.times(1))
                .stateUpdated(eq(new ChannelUID(bridge.getUID(), CHANNEL_EVENT_KIND)), any(State.class));
    }
}
