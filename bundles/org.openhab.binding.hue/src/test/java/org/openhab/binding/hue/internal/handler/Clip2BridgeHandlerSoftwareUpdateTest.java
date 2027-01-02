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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.openhab.binding.hue.internal.HueBindingConstants.THING_TYPE_BRIDGE_API2;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.hue.internal.api.dto.clip1.BridgeConfig;
import org.openhab.binding.hue.internal.api.dto.clip2.Resource;
import org.openhab.binding.hue.internal.api.dto.clip2.ResourceReference;
import org.openhab.binding.hue.internal.api.dto.clip2.enums.UpdateStatusV2;
import org.openhab.binding.hue.internal.connection.Clip2Bridge;
import org.openhab.binding.hue.internal.exceptions.ApiException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingRegistry;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingStatusInfoBuilder;

import com.google.gson.Gson;

/**
 * Tests how {@link Clip2BridgeHandler} reflects software updates of the bridge and of its devices in its status.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null") // Mockito is not designed with null type annotations in mind
class Clip2BridgeHandlerSoftwareUpdateTest {

    private static final String INSTALLING = UpdateStatusV2.INSTALLING.i18nKey();

    private final AtomicReference<ThingStatusInfo> statusInfo = new AtomicReference<>(
            ThingStatusInfoBuilder.create(ThingStatus.ONLINE, ThingStatusDetail.NONE).build());
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private Clip2BridgeHandler handler = mock(Clip2BridgeHandler.class);

    @BeforeEach
    void setUp() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getThingTypeUID()).thenReturn(THING_TYPE_BRIDGE_API2);
        when(bridge.getUID()).thenReturn(new ThingUID(THING_TYPE_BRIDGE_API2, "test"));
        when(bridge.getProperties()).thenReturn(Map.of());
        when(bridge.getConfiguration()).thenReturn(new Configuration());
        when(bridge.getThings()).thenReturn(List.of());
        when(bridge.getStatusInfo()).thenAnswer(invocation -> statusInfo.get());
        when(bridge.getStatus()).thenAnswer(invocation -> statusInfo.get().getStatus());
        doAnswer(invocation -> {
            statusInfo.set(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        handler = new Clip2BridgeHandler(bridge, mock(HttpClientFactory.class), mock(ThingRegistry.class),
                mock(LocaleProvider.class), mock(TranslationProvider.class));
        handler.setCallback(callback);
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    private static Resource softwareUpdate(String id, String state) {
        Resource resource = new Gson().fromJson(
                "{\"type\":\"device_software_update\",\"id\":\"" + id + "\",\"state\":\"" + state + "\"}",
                Resource.class);
        assertNotNull(resource);
        return resource;
    }

    @Test
    void connectionClosedWhileOwnUpdateIsReadyMeansTheBridgeIsUpdatingItself() {
        handler.putSoftwareStatus(BridgeConfig.V1_BRIDGE, UpdateStatusV2.READY_TO_INSTALL);

        assertTrue(handler.isClosedForOwnFirmwareUpdate());

        assertEquals(ThingStatus.OFFLINE, statusInfo.get().getStatus());
        assertEquals(ThingStatusDetail.FIRMWARE_UPDATING, statusInfo.get().getStatusDetail());
        assertEquals(INSTALLING, statusInfo.get().getDescription());
        assertTrue(handler.isUpdatingOwnFirmware());
        // further close events of the same update are expected too
        assertTrue(handler.isClosedForOwnFirmwareUpdate());
    }

    @Test
    void connectionClosedWhileOnlyDeviceUpdatesAreReadyIsAnError() {
        handler.putSoftwareStatus(BridgeConfig.V1_ANY_DEVICE, UpdateStatusV2.READY_TO_INSTALL);

        assertFalse(handler.isClosedForOwnFirmwareUpdate());

        assertEquals(ThingStatus.ONLINE, statusInfo.get().getStatus());
    }

    @Test
    void connectionClosedWithoutPendingUpdateIsAnError() {
        assertFalse(handler.isClosedForOwnFirmwareUpdate());

        assertEquals(ThingStatus.ONLINE, statusInfo.get().getStatus());
    }

    @Test
    void bridgeStaysOnlineWhileADeviceInstallsAnUpdate() {
        handler.onResources(List.of(softwareUpdate("light", "installing")));

        assertEquals(ThingStatus.ONLINE, statusInfo.get().getStatus());
        assertEquals(INSTALLING, statusInfo.get().getDescription());
        assertFalse(handler.isUpdatingOwnFirmware());
        assertFalse(handler.isClosedForOwnFirmwareUpdate());
    }

    @Test
    void bridgeGoesOfflineWhileItInstallsItsOwnUpdate() {
        handler.putSoftwareStatus(BridgeConfig.V1_BRIDGE, UpdateStatusV2.INSTALLING);

        handler.onResources(List.of(softwareUpdate("light", "no_update")));

        assertEquals(ThingStatus.OFFLINE, statusInfo.get().getStatus());
        assertEquals(ThingStatusDetail.FIRMWARE_UPDATING, statusInfo.get().getStatusDetail());
        assertTrue(handler.isUpdatingOwnFirmware());
    }

    @Test
    void bridgeIsNoLongerShownInstallingOnceTheDeviceUpdateIsDone() {
        handler.onResources(List.of(softwareUpdate("light", "installing")));

        handler.onResources(List.of(softwareUpdate("light", "no_update")));

        assertEquals(ThingStatus.ONLINE, statusInfo.get().getStatus());
        assertEquals(ThingStatusDetail.NONE, statusInfo.get().getStatusDetail());
        assertNull(statusInfo.get().getDescription());
    }

    @Test
    void bridgeThatAnswersBeforeItServesEverythingAfterItsUpdateIsStillUpdating() throws Exception {
        Clip2Bridge clip2Bridge = mock(Clip2Bridge.class);
        when(clip2Bridge.getResources(any(ResourceReference.class))).thenThrow(new ApiException("not ready"));
        handler.setClip2Bridge(clip2Bridge);
        handler.putSoftwareStatus(BridgeConfig.V1_BRIDGE, UpdateStatusV2.READY_TO_INSTALL);
        assertTrue(handler.isClosedForOwnFirmwareUpdate());

        handler.checkConnection();

        assertEquals(ThingStatus.OFFLINE, statusInfo.get().getStatus());
        assertEquals(ThingStatusDetail.FIRMWARE_UPDATING, statusInfo.get().getStatusDetail());
        assertTrue(handler.isUpdatingOwnFirmware());
    }

    @Test
    void bridgeThatIsNotBackInTimeAfterItsUpdateIsACommunicationError() throws Exception {
        Clip2Bridge clip2Bridge = mock(Clip2Bridge.class);
        doThrow(new ApiException("Connect Timeout")).when(clip2Bridge).testConnectionState();
        handler.setClip2Bridge(clip2Bridge);
        Instant start = Instant.parse("2026-12-04T12:00:00Z");
        handler.clock = Clock.fixed(start, ZoneOffset.UTC);
        handler.putSoftwareStatus(BridgeConfig.V1_BRIDGE, UpdateStatusV2.READY_TO_INSTALL);
        assertTrue(handler.isClosedForOwnFirmwareUpdate());

        handler.checkConnection();
        assertEquals(ThingStatusDetail.FIRMWARE_UPDATING, statusInfo.get().getStatusDetail());

        handler.clock = Clock.fixed(start.plus(Duration.ofMinutes(16)), ZoneOffset.UTC);
        handler.checkConnection();

        assertEquals(ThingStatus.OFFLINE, statusInfo.get().getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, statusInfo.get().getStatusDetail());
        assertFalse(handler.isUpdatingOwnFirmware());
    }
}
