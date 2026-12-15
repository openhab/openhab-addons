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
package org.openhab.binding.pleos.internal.discovery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.openhab.binding.pleos.internal.PleosBindingConstants;
import org.openhab.binding.pleos.internal.api.PleosApiClient;
import org.openhab.binding.pleos.internal.api.model.PleosVehicleModels.VehiclesResponse;
import org.openhab.binding.pleos.internal.handler.PleosAccountHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Unit tests for {@link PleosVehicleDiscoveryService}.
 *
 * @author Stephan Sandmann - Initial contribution
 */
@NonNullByDefault
public class PleosVehicleDiscoveryServiceTest {

    @Test
    public void testDiscoveredVehiclesPublishedWhenClientRemainsCurrent() throws Exception {
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        ThingUID bridgeUID = new ThingUID(PleosBindingConstants.THING_TYPE_BRIDGE, "testaccount");
        when(bridge.getUID()).thenReturn(bridgeUID);
        when(accountHandler.getThing()).thenReturn(bridge);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        when(accountHandler.isCurrentClient(apiClient)).thenReturn(true);
        when(accountHandler.runIfCurrentClient(eq(apiClient), any())).thenAnswer(invocation -> {
            Runnable action = invocation.getArgument(1);
            action.run();
            return true;
        });

        var vehicle = new VehiclesResponse.VehicleInfo("KMH12345678901234", "My Car", "IONIQ 5", "EV", "NE");
        when(apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(vehicle))));

        PleosVehicleDiscoveryService service = new PleosVehicleDiscoveryService();
        service.setThingHandler(accountHandler);

        List<DiscoveryResult> discovered = new CopyOnWriteArrayList<>();
        CountDownLatch discoveredLatch = new CountDownLatch(1);
        service.addDiscoveryListener(createCapturingListener(discovered, discoveredLatch));

        service.startScan();

        assertTrue(discoveredLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, discovered.size());
        assertEquals(new ThingUID(PleosBindingConstants.THING_TYPE_VEHICLE, bridgeUID, "KMH12345678901234"),
                discovered.get(0).getThingUID());
    }

    @Test
    public void testDiscoveryDiscardedWhenClientReplacedBeforePublication() throws Exception {
        PleosAccountHandler accountHandler = mock(PleosAccountHandler.class);
        PleosApiClient apiClient = mock(PleosApiClient.class);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID(PleosBindingConstants.THING_TYPE_BRIDGE, "testaccount"));
        when(accountHandler.getThing()).thenReturn(bridge);
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        // Simulate client still current during request, but replaced before publication step acquires lifecycle lock
        when(accountHandler.isCurrentClient(apiClient)).thenReturn(true);
        when(accountHandler.runIfCurrentClient(eq(apiClient), any())).thenReturn(false);

        var vehicle = new VehiclesResponse.VehicleInfo("KMH12345678901234", "My Car", "IONIQ 5", "EV", "NE");
        when(apiClient.getVehicles())
                .thenReturn(new VehiclesResponse(new VehiclesResponse.VehiclesData(List.of(vehicle))));

        PleosVehicleDiscoveryService service = new PleosVehicleDiscoveryService();
        service.setThingHandler(accountHandler);

        List<DiscoveryResult> discovered = new CopyOnWriteArrayList<>();
        DiscoveryListener listener = createCapturingListener(discovered, null);
        service.addDiscoveryListener(listener);

        service.startScan();

        verify(listener, after(200).never()).thingDiscovered(any(), any());
        assertTrue(discovered.isEmpty());
    }

    @Test
    public void testRealAccountHandlerClientReplacementDiscardsInFlightDiscovery() throws Exception {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(new ThingUID(PleosBindingConstants.THING_TYPE_BRIDGE, "testaccount"));
        when(bridge.getConfiguration())
                .thenReturn(new Configuration(Map.of("clientId", "id", "clientSecret", "secret", "brand", "HYUNDAI")));

        CountDownLatch vehiclesRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseVehiclesResponse = new CountDownLatch(1);

        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.newRequest(anyString())).thenAnswer(invocation -> {
            String url = invocation.getArgument(0);
            Request request = mock(Request.class);
            when(request.method(any(HttpMethod.class))).thenReturn(request);
            when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
            when(request.headers(any())).thenReturn(request);
            when(request.body(any())).thenReturn(request);

            ContentResponse response = mock(ContentResponse.class);
            when(response.getStatus()).thenReturn(HttpStatus.OK_200);
            if (url.contains("personal-token")) {
                when(response.getContentAsString())
                        .thenReturn("{\"data\":{\"accessToken\":\"tok\",\"expiresIn\":3600}}");
                when(request.send()).thenReturn(response);
            } else if (url.contains("/v1/vehicles/consent")) {
                when(response.getContentAsString()).thenReturn(
                        "{\"data\":{\"vehicles\":[{\"vin\":\"KMH12345678901234\",\"type\":\"EV\",\"sellname\":\"IONIQ 5\"}]}}");
                when(request.send()).thenAnswer(sendInv -> {
                    vehiclesRequestStarted.countDown();
                    releaseVehiclesResponse.await(5, TimeUnit.SECONDS);
                    return response;
                });
            } else {
                when(response.getContentAsString()).thenReturn("{\"data\":null}");
                when(request.send()).thenReturn(response);
            }
            return request;
        });

        TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("UTC"));
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);

        PleosAccountHandler accountHandler = new PleosAccountHandler(bridge, httpClient, timeZoneProvider);
        accountHandler.setCallback(callback);

        PleosVehicleDiscoveryService service = new PleosVehicleDiscoveryService();
        service.setThingHandler(accountHandler);

        List<DiscoveryResult> discovered = new CopyOnWriteArrayList<>();
        DiscoveryListener listener = createCapturingListener(discovered, null);
        service.addDiscoveryListener(listener);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            accountHandler.initialize();

            Future<?> scanFuture = executor.submit((Runnable) service::startScan);
            assertTrue(vehiclesRequestStarted.await(5, TimeUnit.SECONDS));

            // Replace the API client while the discovery request is still in flight
            accountHandler.initialize();

            releaseVehiclesResponse.countDown();
            scanFuture.get(5, TimeUnit.SECONDS);

            verify(listener, after(200).never()).thingDiscovered(any(), any());
            assertTrue(discovered.isEmpty());
        } finally {
            releaseVehiclesResponse.countDown();
            executor.shutdownNow();
            accountHandler.dispose();
        }
    }

    private static DiscoveryListener createCapturingListener(List<DiscoveryResult> discovered,
            @Nullable CountDownLatch latch) {
        DiscoveryListener listener = mock(DiscoveryListener.class);
        doAnswer(invocation -> {
            DiscoveryResult result = invocation.getArgument(1);
            discovered.add(result);
            if (latch != null) {
                latch.countDown();
            }
            return null;
        }).when(listener).thingDiscovered(any(), any());
        return listener;
    }
}
