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
package org.openhab.binding.samsungtv.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jupnp.UpnpService;
import org.jupnp.model.message.header.UDADeviceTypeHeader;
import org.jupnp.model.meta.DeviceDetails;
import org.jupnp.model.meta.RemoteDevice;
import org.jupnp.model.meta.RemoteDeviceIdentity;
import org.jupnp.model.meta.RemoteService;
import org.jupnp.model.types.DeviceType;
import org.jupnp.model.types.UDADeviceType;
import org.jupnp.model.types.UDN;
import org.jupnp.registry.Registry;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.io.transport.upnp.UpnpIOService;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for {@link MediaRendererSearch} and its use in {@link SamsungTvHandler}
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class MediaRendererSearchTest {

    private static final String TV = "192.0.2.1";
    private static final String OTHER_HOST = "192.0.2.2";

    private final Queue<FutureTask<?>> queuedSearches = new ArrayDeque<>();
    private boolean missing = true;
    private int searches = 0;
    private final MediaRendererSearch mediaRendererSearch = new MediaRendererSearch(this::queue, () -> missing,
            () -> searches++);

    @SuppressWarnings("null")
    private final UpnpService upnpService = mock(UpnpService.class, RETURNS_DEEP_STUBS);
    @SuppressWarnings("null")
    private final Thing thing = mock(Thing.class);
    private @NonNullByDefault({}) SamsungTvHandler handler;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() {
        when(thing.getUID()).thenReturn(new ThingUID("samsungtv:tv:test"));
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(thing.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("hostName", TV, "protocol", "Legacy", "refreshInterval", 1000)));
        handler = new SamsungTvHandler(thing, mock(UpnpIOService.class), upnpService, mock(WebSocketFactory.class),
                mock(HttpClient.class));
        handler.setCallback(mock(ThingHandlerCallback.class));
        handler.initialized = true;
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    private Future<?> queue(Runnable search) {
        FutureTask<@Nullable Void> queuedSearch = new FutureTask<>(search, null);
        queuedSearches.add(queuedSearch);
        return queuedSearch;
    }

    private void runQueuedSearches() {
        while (!queuedSearches.isEmpty()) {
            queuedSearches.remove().run();
        }
    }

    @SuppressWarnings("null")
    private RemoteDevice device(String host, String type) throws Exception {
        RemoteDevice device = mock(RemoteDevice.class, RETURNS_DEEP_STUBS);
        when(device.getIdentity().getDescriptorURL()).thenReturn(URI.create("http://" + host + ":9197/").toURL());
        when(device.getIdentity().getUdn().getIdentifierString()).thenReturn(type);
        when(device.getDetails().getModelDetails().getModelName()).thenReturn("QE65Q80TATXXH");
        when(device.getType().getType()).thenReturn(type);
        when(device.findDevices(any(DeviceType.class))).thenReturn(new RemoteDevice[0]);
        return device;
    }

    private RemoteDevice realDevice(DeviceType type, RemoteDevice... embeddedDevices) throws Exception {
        RemoteDeviceIdentity identity = new RemoteDeviceIdentity(new UDN(type.getType()), 1800,
                URI.create("http://" + TV + ":9197/").toURL(), new byte[0], InetAddress.getByName(TV));
        return new RemoteDevice(identity, type, new DeviceDetails(type.getType()), new RemoteService[0],
                embeddedDevices);
    }

    private void register(RemoteDevice... devices) {
        Registry registry = upnpService.getRegistry();
        doReturn(List.of(devices)).when(registry).getDevices();
        doReturn(List.of(devices)).when(registry).getRemoteDevices();
    }

    private void add(String host, String type) throws Exception {
        RemoteDevice device = device(host, type);
        register(device);
        handler.remoteDeviceAdded(upnpService.getRegistry(), device);
    }

    private void verifySearch() {
        verify(upnpService.getControlPoint(), timeout(10000))
                .search(argThat(header -> header instanceof UDADeviceTypeHeader
                        && "urn:schemas-upnp-org:device:MediaRenderer:1".equals(header.getString())), eq(1));
    }

    private void verifyNoSearch() {
        verify(upnpService.getControlPoint(), after(3000).never()).search(any(), anyInt());
    }

    @Test
    public void burstOfDevicesGivesOneSearch() {
        mediaRendererSearch.devicesChecked();
        mediaRendererSearch.devicesChecked();
        runQueuedSearches();
        assertEquals(1, searches);
    }

    @Test
    public void mediaRendererFoundBeforeTheQueuedSearchRunsIsNotSearchedFor() {
        mediaRendererSearch.devicesChecked();
        missing = false;
        runQueuedSearches();
        assertEquals(0, searches);
    }

    @Test
    public void deviceAfterASearchSearchesAgain() {
        mediaRendererSearch.devicesChecked();
        runQueuedSearches();
        mediaRendererSearch.devicesChecked();
        runQueuedSearches();
        assertEquals(2, searches);
    }

    @Test
    public void cancelledSearchDoesNotRun() {
        mediaRendererSearch.devicesChecked();
        mediaRendererSearch.cancel();
        runQueuedSearches();
        assertEquals(0, searches);
    }

    @Test
    public void deviceAfterCancelQueuesNothing() {
        mediaRendererSearch.cancel();
        mediaRendererSearch.devicesChecked();
        assertTrue(queuedSearches.isEmpty());
    }

    @Test
    public void nothingIsQueuedWhileTheMediaRendererIsKnown() {
        missing = false;
        mediaRendererSearch.devicesChecked();
        assertTrue(queuedSearches.isEmpty());
    }

    @Test
    public void otherDeviceOfTheTvSearchesForTheMediaRenderer() throws Exception {
        add(TV, "dialreceiver");
        verifySearch();
    }

    @Test
    public void knownDeviceOfTheTvThatIsUpdatedSearchesForTheMediaRenderer() throws Exception {
        RemoteDevice knownDevice = device(TV, "dialreceiver");
        register(knownDevice);
        handler.remoteDeviceUpdated(upnpService.getRegistry(), knownDevice);
        verifySearch();
    }

    @Test
    public void updatedDeviceOfAnotherHostSearchesForNothing() throws Exception {
        register(device(TV, "dialreceiver"));
        handler.remoteDeviceUpdated(upnpService.getRegistry(), device(OTHER_HOST, "dialreceiver"));
        verifyNoSearch();
    }

    @Test
    public void startWithOnlyAnotherDeviceOfTheTvSearchesForTheMediaRenderer() throws Exception {
        register(device(TV, "dialreceiver"));
        handler.initialize();
        verifySearch();
    }

    @Test
    public void restartSearchesForTheMediaRenderer() throws Exception {
        register(device(TV, "dialreceiver"));
        handler.dispose();
        handler.initialize();
        verifySearch();
    }

    @Test
    public void searchQueuedBeforeDisposeDoesNotRunAfterARestart() throws Exception {
        add(TV, "dialreceiver");
        handler.dispose();
        register();
        handler.initialize();
        register(device(TV, "dialreceiver"));
        verifyNoSearch();
    }

    @Test
    public void deviceAddedAfterDisposeIsNotSearchedFor() throws Exception {
        handler.dispose();
        add(TV, "dialreceiver");
        verifyNoSearch();
    }

    @Test
    public void checkOvertakenByARestartQueuesNothing() throws Exception {
        RemoteDevice device = device(TV, "dialreceiver");
        Registry registry = upnpService.getRegistry();
        register();
        doAnswer(invocation -> {
            register();
            handler.dispose();
            handler.initialize();
            return List.of(device);
        }).when(registry).getRemoteDevices();
        handler.remoteDeviceAdded(registry, device);
        register(device);
        verifyNoSearch();
    }

    @Test
    public void mediaRendererWithoutServiceIsNotMissing() throws Exception {
        register(device(TV, "MediaRenderer"), device(TV, "dialreceiver"));
        assertFalse(handler.isMediaRendererMissing());
    }

    @Test
    public void mediaRendererEmbeddedInAnotherDeviceIsNotMissing() throws Exception {
        register(realDevice(new UDADeviceType("Basic"), realDevice(new UDADeviceType("MediaRenderer"))));
        assertFalse(handler.isMediaRendererMissing());
    }

    @Test
    public void mediaRendererIsMissingWhenOnlyAnotherDeviceIsEmbedded() throws Exception {
        register(realDevice(new UDADeviceType("Basic"), realDevice(new UDADeviceType("dialreceiver"))));
        assertTrue(handler.isMediaRendererMissing());
    }

    @Test
    public void mediaRendererOfAnotherNamespaceIsNotMissing() throws Exception {
        register(realDevice(new DeviceType("samsung.com", "MediaRenderer")));
        assertFalse(handler.isMediaRendererMissing());
    }

    @Test
    public void mediaRendererOfAnotherHostDoesNotCount() throws Exception {
        register(device(OTHER_HOST, "MediaRenderer"), device(TV, "dialreceiver"));
        assertTrue(handler.isMediaRendererMissing());
    }

    @Test
    public void registeredMediaRendererIsNotMissing() throws Exception {
        add(TV, "MediaRenderer");
        assertFalse(handler.isMediaRendererMissing());
    }

    @Test
    public void mediaRendererIsNotMissingWhileOnlyAnotherHostIsRegistered() throws Exception {
        add(OTHER_HOST, "dialreceiver");
        assertFalse(handler.isMediaRendererMissing());
    }
}
