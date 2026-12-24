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
package org.openhab.binding.ecoflow.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.binding.ecoflow.internal.handler.EcoflowApiHandler;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/**
 * Tests how the {@link EcoflowDeviceDiscoveryService} determines the thing type.
 *
 * @author Thomas Foks - Initial contribution
 */
@NonNullByDefault
class EcoflowDeviceDiscoveryServiceTest {
    @Test
    void supportsAllDiscoverableThingTypes() {
        final EcoflowDeviceDiscoveryService service;
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString()))
                    .thenReturn(mock(ScheduledExecutorService.class));
            service = new EcoflowDeviceDiscoveryService();
        }
        for (String id : List.of("delta2", "delta2-max", "powerstream", "stream-microinverter", "stream-ac",
                "stream-max", "stream-pro")) {
            assertTrue(service.getSupportedThingTypes().contains(new ThingTypeUID("ecoflow", id)), id);
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = { //
            "BK01Z1234, null, STREAM Mikro-Wechselrichter-2013, stream-microinverter", //
            "BK01Z1234, null, STREAM AC Garage, stream-microinverter", //
            "BK01Z1234, '', Garage, stream-microinverter", //
            "BK01ZE1234, null, Garage, stream-microinverter", //
            "BK41Z1234, null, Garage, stream-max", //
            "BK31Z1234, '', STREAM AC Garage, stream-pro", //
            "BK51Z1234, null, Garage, stream-ac", //
            "XX1234, ' ', STREAM Max-1234, stream-max", //
            "XX1234, null, STREAM AC-1234, stream-ac", //
            "XX1234, null, STREAM AC Pro-1234, stream-pro", //
            "XX1234, DELTA 2, STREAM AC, delta2", //
            "XX1234, STREAM Ultra (US), Garage, stream-pro", //
            "XX1234, null, Garage, null" })
    void determinesThingType(String serialNumber, @Nullable String productName, String deviceName,
            @Nullable String expectedType) throws Exception {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.submit(any(Runnable.class))).thenAnswer(i -> {
            ((Runnable) i.getArgument(0)).run();
            return mock(Future.class);
        });
        doAnswer(i -> {
            ((Runnable) i.getArgument(0)).run();
            return null;
        }).when(scheduler).execute(any());
        final EcoflowDeviceDiscoveryService service;
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            service = new EcoflowDeviceDiscoveryService();
        }

        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID("ecoflow", "ecoflow-api", "account"));
        when(bridge.getThings()).thenReturn(List.of());
        EcoflowApiHandler handler = mock(EcoflowApiHandler.class);
        when(handler.getThing()).thenReturn(bridge);
        service.setThingHandler(handler);
        DiscoveryListener listener = mock(DiscoveryListener.class);
        service.addDiscoveryListener(listener);

        JsonObject device = new JsonObject();
        device.addProperty("sn", serialNumber);
        device.addProperty("productName", productName);
        device.addProperty("deviceName", deviceName);
        EcoflowApi api = mock(EcoflowApi.class);
        when(api.getDeviceList()).thenReturn(
                List.of(Objects.requireNonNull(new Gson().fromJson(device, DeviceListResponseEntry.class))));

        service.startScanningWithApi(api);

        ArgumentCaptor<DiscoveryResult> results = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, atLeast(0)).thingDiscovered(any(), results.capture());
        assertEquals(Stream.ofNullable(expectedType).toList(),
                results.getAllValues().stream().map(r -> r.getThingTypeUID().getId()).toList());
    }
}
