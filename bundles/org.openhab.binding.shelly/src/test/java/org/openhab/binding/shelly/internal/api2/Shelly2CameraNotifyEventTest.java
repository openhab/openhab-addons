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
package org.openhab.binding.shelly.internal.api2;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.shelly.internal.ShellyDevices.THING_TYPE_SHELLYPLUSCAMERA;

import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.junit.jupiter.api.Test;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingRuntimeConfig;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.binding.shelly.internal.handler.ShellyThingTable;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Thing;

/**
 * Tests for {@link Shelly2ApiRpc} camera notify-event handling.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class Shelly2CameraNotifyEventTest {

    @Test
    void configChangedRefreshesSettings() throws ShellyApiException {
        ShellyThingInterface thing = mockThing();
        newRpc(thing).onNotifyEvent(eventJson("config_changed"));
        verify(thing).requestUpdates(1, true);
        verify(thing, never()).updateDeviceStatus(any());
    }

    @Test
    void motionEventUpdatesCameraStatus() throws ShellyApiException {
        ShellyThingInterface thing = mockThing();
        newRpc(thing).onNotifyEvent(eventJson("motion"));
        verify(thing).updateDeviceStatus(any());
        verify(thing, never()).requestUpdates(anyInt(), anyBoolean());
    }

    @Test
    void zoneConfigChangedRefreshesSettings() throws ShellyApiException {
        ShellyThingInterface thing = mockThing();
        newRpc(thing).onNotifyEvent(eventJson("camerazone:200", 200, "config_changed"));
        verify(thing).requestUpdates(1, true);
        verify(thing, never()).onCameraZoneEvent(anyInt(), anyString());
    }

    @Test
    void zoneMotionEventUpdatesZone() throws ShellyApiException {
        ShellyThingInterface thing = mockThing();
        newRpc(thing).onNotifyEvent(eventJson("camerazone:200", 200, "motion"));
        verify(thing).onCameraZoneEvent(200, "motion");
        verify(thing, never()).requestUpdates(anyInt(), anyBoolean());
    }

    private static String eventJson(String event) {
        return eventJson("camera:0", 0, event);
    }

    private static String eventJson(String component, int id, String event) {
        return """
                {"src":"shellycamera-test","params":{"ts":1.0,"events":[{"component":"%s","id":%d,"event":"%s"}]}}
                """.formatted(component, id, event);
    }

    private static ShellyThingInterface mockThing() {
        Thing ohThing = mock(Thing.class);
        when(ohThing.getThingTypeUID()).thenReturn(THING_TYPE_SHELLYPLUSCAMERA);
        ShellyThingInterface thing = mock(ShellyThingInterface.class);
        when(thing.getThing()).thenReturn(ohThing);
        when(thing.getHttpClient()).thenReturn(mock(HttpClient.class));
        when(thing.getProfile()).thenReturn(new ShellyDeviceProfile(THING_TYPE_SHELLYPLUSCAMERA));
        return thing;
    }

    private static Shelly2ApiRpc newRpc(ShellyThingInterface thing) {
        ShellyBindingConfiguration raw = ShellyBindingConfiguration
                .fromProperties(Map.of(ShellyBindingConfiguration.CONFIG_LOCAL_IP, "192.168.1.1"));
        ShellyBindingRuntimeConfig bindingConfig = new ShellyBindingRuntimeConfig(raw, 8080,
                mock(NetworkAddressService.class));
        ShellyApiConfiguration config = new ShellyApiConfiguration(bindingConfig, "test-camera", "");
        return new Shelly2ApiRpc("test-camera", mock(ShellyThingTable.class), thing, config,
                mock(WebSocketClient.class), mock(ScheduledExecutorService.class));
    }
}
