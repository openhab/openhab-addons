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
package org.openhab.binding.lutron.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.lutron.internal.config.LeapBridgeConfig;
import org.openhab.binding.lutron.internal.discovery.LeapDeviceDiscoveryService;
import org.openhab.binding.lutron.internal.protocol.DeviceCommand;
import org.openhab.binding.lutron.internal.protocol.GroupCommand;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand;
import org.openhab.binding.lutron.internal.protocol.TunableLightCommand.Setting;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapMessageParser;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
import org.openhab.binding.lutron.internal.protocol.leap.dto.ColorTuningStatus;
import org.openhab.binding.lutron.internal.protocol.leap.dto.Zone;
import org.openhab.binding.lutron.internal.protocol.lip.LutronCommandType;
import org.openhab.binding.lutron.internal.protocol.lip.LutronOperation;
import org.openhab.binding.lutron.internal.protocol.lip.TargetType;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests connection recovery through the LEAP handler lifecycle.
 *
 * @author Cody Cutrer - Initial contribution
 * @author Christopher Smith - Button group mapping, processor detection, Smart Away, battery and zone tests
 */
@NonNullByDefault
@Timeout(20)
class LeapBridgeHandlerTest {
    private static final String INITIALIZATION_RESPONSES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition"},"Body":{"Devices":[]}}
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            """;

    private static final String PROJECT_RESPONSE = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneProjectDefinition"},\
            "Body":{"Project":{"ProductType":"Lutron Caseta Project","MasterDeviceList":{"Devices":[]}}}}
            """;
    private static final String PICO_DEFINITIONS = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition"},"Body":{"Devices":[]}}
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleButtonGroupDefinition"},\
            "Body":{"ButtonGroups":[{"href":"/buttongroup/1","Parent":{"href":"/device/2"},"Buttons":[{"href":"/button/5"}]}]}}
            """;
    private static final String PICO_PRESS = """
            {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"OneButtonStatusEvent"},\
            "Body":{"ButtonStatus":{"Button":{"href":"/button/5"},"ButtonEvent":{"EventType":"Press"}}}}
            """;

    private static final String KEYPAD_BUTTON_GROUPS = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleButtonGroupDefinition",\
            "StatusCode":"200 OK","Url":"/buttongroup"},"Body":{"ButtonGroups":[\
            {"href":"/buttongroup/1","Parent":{"href":"/device/5"},\
            "Buttons":[{"href":"/button/101"},{"href":"/button/102"}]},\
            {"href":"/buttongroup/2","Parent":{"href":"/device/5"},\
            "Buttons":[{"href":"/button/103"},{"href":"/button/104"}]}]}}""";

    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final Bridge bridge = mock(Bridge.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final Queue<SSLSocket> sockets = new ArrayDeque<>();
    private final BlockingQueue<ThingStatusInfo> statuses = new LinkedBlockingQueue<>();
    private final BlockingQueue<ScheduledTask> tasks = new LinkedBlockingQueue<>();
    private final BlockingQueue<Runnable> heartbeats = new LinkedBlockingQueue<>();
    private final BlockingQueue<Runnable> batteryReads = new LinkedBlockingQueue<>();
    private final LeapBridgeHandler handler = new LeapBridgeHandler(bridge, scheduler) {
        @Override
        SSLSocket createSocket(SSLSocketFactory factory) {
            return sockets.remove();
        }
    };

    @BeforeEach
    void setUp(@TempDir Path directory) throws Exception {
        Path keystoreFile = directory.resolve("test-keystore");
        char[] password = "test-password".toCharArray();
        KeyStore keystore = KeyStore.getInstance(KeyStore.getDefaultType());
        keystore.load(null, password);
        try (OutputStream output = Files.newOutputStream(keystoreFile)) {
            keystore.store(output, password);
        }
        AtomicReference<ThingStatusInfo> status = new AtomicReference<>(
                new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(bridge.getUID()).thenReturn(new ThingUID("lutron:leapbridge:test"));
        when(bridge.getConfiguration()).thenReturn(new Configuration(Map.of("ipAddress", "127.0.0.1", "keystore",
                keystoreFile.toString(), "keystorePassword", new String(password), "reconnect", 2)));
        when(bridge.getStatusInfo()).thenAnswer(invocation -> status.get());
        doAnswer(invocation -> {
            ThingStatusInfo info = invocation.getArgument(1);
            status.set(info);
            statuses.add(info);
            return null;
        }).when(callback).statusUpdated(any(), any());
        handler.setCallback(callback);

        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            tasks.add(new ScheduledTask(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    future));
            return future;
        });
        when(scheduler.scheduleWithFixedDelay(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    TimeUnit unit = invocation.getArgument(3);
                    (unit == TimeUnit.HOURS ? batteryReads : heartbeats).add(invocation.getArgument(0));
                    return mock(ScheduledFuture.class);
                });
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    @Test
    void retriesAfterEofAndRepeatedConnectionFailures() throws IOException {
        PipedOutputStream first = startOnline(false, new AtomicBoolean());
        SSLSocket refused = mock(SSLSocket.class);
        doThrow(new ConnectException("Connection refused")).when(refused).connect(any(), anyInt());
        SSLSocket timedOut = mock(SSLSocket.class);
        doThrow(new SocketTimeoutException("Handshake timed out")).when(timedOut).startHandshake();
        SSLSocket unresolved = mock(SSLSocket.class);
        doThrow(new UnknownHostException("Bridge hostname unavailable")).when(unresolved).connect(any(), anyInt());
        sockets.add(refused);
        sockets.add(timedOut);
        sockets.add(unresolved);
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(refused).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(timedOut).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(unresolved).close();
        nextTask(2, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);

        recovered.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES);
    }

    @Test
    void delaysRetriesUntilInitializedAndSendsOneProjectRequestPerConnection() throws Exception {
        PipedOutputStream first = startOnline(false, new AtomicBoolean());
        addConnection(false, new AtomicBoolean(true));
        BlockingQueue<String> earlyRequests = new LinkedBlockingQueue<>();
        PipedOutputStream early = addConnection(false, recordRequests(earlyRequests));
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        assertLostConnection();
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        assertEquals(Request.getProject(), earlyRequests.poll(5, TimeUnit.SECONDS));

        early.close();
        assertLostConnection();
        handler.sendCommand(new LeapCommand(Request.ping()));
        nextTask(2, TimeUnit.MINUTES).command().run();
        assertEquals(Request.getProject(), recoveredRequests.poll(5, TimeUnit.SECONDS));
        assertEquals(Request.ping(), recoveredRequests.poll(5, TimeUnit.SECONDS));
        finishInitialization(recovered);
    }

    @Test
    void reconnectsAfterReadFailure() throws IOException {
        PipedOutputStream first = startOnline(true, new AtomicBoolean());
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        first.close();

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);
    }

    @Test
    void reconnectsAfterWriteFailure() throws IOException {
        AtomicBoolean failWrites = new AtomicBoolean();
        startOnline(false, failWrites);
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());

        failWrites.set(true);
        handler.sendCommand(new LeapCommand(Request.ping()));

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);
    }

    @Test
    void retriesInFlightCommandWhenReaderDisconnectsFirst() throws Exception {
        String command = Request.ping();
        CountDownLatch writingCommand = new CountDownLatch(1);
        PipedOutputStream first = addConnection(false, new OutputStream() {
            @Override
            public void write(int value) {
            }

            @Override
            public void write(byte @Nullable [] bytes, int offset, int length) throws IOException {
                if (bytes != null
                        && (command + "\n").equals(new String(bytes, offset, length, StandardCharsets.UTF_8))) {
                    writingCommand.countDown();
                    try {
                        assertTrue(new CountDownLatch(1).await(5, TimeUnit.SECONDS), "Sender was not interrupted");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Write failed after disconnect", e);
                    }
                }
            }
        });
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));
        start(first);
        handler.sendCommand(new LeapCommand(command));
        assertTrue(writingCommand.await(5, TimeUnit.SECONDS));

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(recovered);

        awaitRequest(recoveredRequests, command);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void restoresPicoSubscriptionAndDispatchesPressAfterReconnect() throws Exception {
        PicoKeypadHandler pico = mock(PicoKeypadHandler.class);
        when(pico.getIntegrationId()).thenReturn(2);
        BlockingQueue<String> firstRequests = new LinkedBlockingQueue<>();
        PipedOutputStream first = addConnection(false, recordRequests(firstRequests));
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));

        handler.initialize();
        handler.childHandlerInitialized(pico, mock(Thing.class));
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishPicoInitialization(first, firstRequests);
        first.write(PICO_PRESS.getBytes(StandardCharsets.UTF_8));
        verify(pico, timeout(5_000)).handleUpdate(LutronCommandType.DEVICE, "1",
                String.valueOf(DeviceCommand.ACTION_PRESS));

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishPicoInitialization(recovered, recoveredRequests);
        recovered.write(PICO_PRESS.getBytes(StandardCharsets.UTF_8));

        verify(pico, timeout(5_000).times(2)).handleUpdate(LutronCommandType.DEVICE, "1",
                String.valueOf(DeviceCommand.ACTION_PRESS));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Lutron RadioRA 3 Project", "Lutron HWQS Project", "Lutron Athena Project" })
    void processorProjectSubscribesToZoneStatus(String productType) throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());

        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", productType).getBytes(StandardCharsets.UTF_8));

        List<String> sent = requestsForProject(requests);
        assertTrue(sent.contains(Request.getZoneStatuses()));
        assertTrue(sent.contains(Request.subscribeZoneStatus()));
        assertFalse(sent.contains(Request.subscribeAwayStatus()));
        assertFalse(sent.contains(Request.subscribeDeviceStatus()));
        assertFalse(sent.stream().anyMatch(LeapBridgeHandlerTest::isDeviceStatusRead));
        assertEquals(Boolean.FALSE, handler.reportsBatteryLevels());

        ChannelUID smartAway = new ChannelUID(bridge.getUID(), "smartAway");
        handler.handleCommand(smartAway, OnOffType.ON);
        handler.handleCommand(smartAway, RefreshType.REFRESH);
        String marker = Request.getDevices();
        handler.handleCommand(new ChannelUID(bridge.getUID(), "command"), new StringType(marker));
        assertEquals(marker, requests.poll(5, TimeUnit.SECONDS));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"ProductType\":\"Lutron Caseta Project\",", "" })
    void casetaProjectReadsDevicesWithoutZoneSubscription(String productType) throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());

        // A project without a product type is read like a Caseta project
        hub.write(PROJECT_RESPONSE.replace("\"ProductType\":\"Lutron Caseta Project\",", productType)
                .getBytes(StandardCharsets.UTF_8));

        List<String> sent = requestsForProject(requests);
        assertTrue(sent.contains(Request.getDevices()));
        assertFalse(sent.contains(Request.subscribeZoneStatus()));
        assertTrue(sent.contains(Request.subscribeAwayStatus()));
        assertTrue(sent.contains(Request.subscribeDeviceStatus()));
        assertTrue(sent.stream().anyMatch(LeapBridgeHandlerTest::isDeviceStatusRead));
        assertTrue(sent.contains(Request.getVirtualButtons()));
        assertEquals(Boolean.TRUE, handler.reportsBatteryLevels());
    }

    /**
     * Collects the requests sent for a project definition. The occupancy subscription is the last of them.
     */
    private List<String> requestsForProject(BlockingQueue<String> requests) throws InterruptedException {
        List<String> sent = new ArrayList<>();
        do {
            String request = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(request, "Missing occupancy group subscription");
            sent.add(request);
        } while (!Request.subscribeOccupancyGroupStatus().equals(sent.get(sent.size() - 1)));
        return sent;
    }

    private static final String PROCESSOR_ZONES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleZoneDefinition",\
            "StatusCode":"200 OK","Url":"/area/547/associatedzone"},"Body":{"Zones":[\
            {"href":"/zone/1361","Name":"Vanities","ControlType":"Dimmed","AssociatedArea":{"href":"/area/547"}},\
            {"href":"/zone/1377","Name":"Shower","ControlType":"Dimmed","AssociatedArea":{"href":"/area/547"}}]}}
            """;
    private static final String RA3_PROJECT = PROJECT_RESPONSE.replace("Lutron Caseta Project",
            "Lutron RadioRA 3 Project");
    private static final String NO_BUTTON_GROUPS = """
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            """;
    private static final String PROCESSOR_DEVICES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":[\
            {"href":"/device/1354","DeviceType":"SunnataDimmer","LocalZones":[{"href":"/zone/1377"}]}]}}
            """;

    @Test
    void processorZoneWithoutDeviceIsAddressedByItsZone() throws Exception {
        LeapDeviceDiscoveryService discovery = mock(LeapDeviceDiscoveryService.class);
        handler.setDiscoveryService(discovery);
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        LutronHandler panelLoad = mock(LutronHandler.class);
        when(panelLoad.getIntegrationId()).thenReturn(1361);
        handler.childHandlerInitialized(panelLoad, mock(Thing.class));
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(1354);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        hub.write((PROCESSOR_ZONES + PROCESSOR_DEVICES).getBytes(StandardCharsets.UTF_8));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Zone>> zones = ArgumentCaptor.forClass(List.class);
        verify(discovery, timeout(5_000)).processZoneDefinitions(zones.capture(), any());
        assertEquals(List.of(1361), zones.getValue().stream().map(Zone::getZone).toList());

        handler.sendCommand(new OutputCommand(TargetType.DIMMER, LutronOperation.EXECUTE, 1361,
                OutputCommand.ACTION_ZONELEVEL, 50, null, null));
        awaitRequest(requests, Request.goToLevel(1361, 50));
        handler.sendCommand(new OutputCommand(TargetType.DIMMER, LutronOperation.EXECUTE, 1354,
                OutputCommand.ACTION_ZONELEVEL, 30, null, null));
        awaitRequest(requests, Request.goToLevel(1377, 30));

        hub.write(zoneLevel(1361, 40).getBytes(StandardCharsets.UTF_8));
        hub.write(zoneLevel(1377, 20).getBytes(StandardCharsets.UTF_8));
        verify(panelLoad, timeout(5_000)).handleUpdate(LutronCommandType.OUTPUT, "1", "40");
        verify(dimmer, timeout(5_000)).handleUpdate(LutronCommandType.OUTPUT, "1", "20");
    }

    // Shaped like the HomeWorks QSX device and zone lists in pylutron-caseta's tests (tests/responses/hwqsx), where
    // several KetraD3 lamps list one SpectrumTune zone and a Lumaris strip lists a WhiteTune zone
    private static final String KETRA_DEVICES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":[\
            {"href":"/device/1700","DeviceType":"KetraD3","LocalZones":[{"href":"/zone/1692"}]},\
            {"href":"/device/1701","DeviceType":"KetraD3","LocalZones":[{"href":"/zone/1692"}]},\
            {"href":"/device/990","DeviceType":"Lumaris","LocalZones":[{"href":"/zone/989"}]},\
            {"href":"/device/1354","DeviceType":"SunnataDimmer","LocalZones":[{"href":"/zone/1377"}]}]}}
            """;
    private static final String KETRA_ZONES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleZoneDefinition",\
            "StatusCode":"200 OK","Url":"/area/547/associatedzone"},"Body":{"Zones":[\
            {"href":"/zone/1692","Name":"Downlights","ControlType":"SpectrumTune","AssociatedArea":{"href":"/area/547"}},\
            {"href":"/zone/989","Name":"Cove","ControlType":"WhiteTune","AssociatedArea":{"href":"/area/547"}},\
            {"href":"/zone/1377","Name":"Shower","ControlType":"Dimmed","AssociatedArea":{"href":"/area/547"}}]}}
            """;

    @Test
    void processorZonesOfKetraAndLumarisDevicesAreAddressedByTheirZone() throws Exception {
        LeapDeviceDiscoveryService discovery = mock(LeapDeviceDiscoveryService.class);
        handler.setDiscoveryService(discovery);
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        LutronHandler downlights = mock(LutronHandler.class);
        when(downlights.getIntegrationId()).thenReturn(1692);
        handler.childHandlerInitialized(downlights, mock(Thing.class));
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron HWQS Project")
                .getBytes(StandardCharsets.UTF_8));
        requestsForProject(requests);

        hub.write((KETRA_ZONES + KETRA_DEVICES).getBytes(StandardCharsets.UTF_8));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Zone>> zones = ArgumentCaptor.forClass(List.class);
        verify(discovery, timeout(5_000)).processZoneDefinitions(zones.capture(), any());
        assertEquals(Set.of(1692, 989), Set.copyOf(zones.getValue().stream().map(Zone::getZone).toList()));

        handler.sendCommand(new OutputCommand(TargetType.DIMMER, LutronOperation.EXECUTE, 1692,
                OutputCommand.ACTION_ZONELEVEL, 50, null, null));
        awaitRequest(requests, Request.goToLevel(1692, 50));
        hub.write(zoneLevel(1692, 40).getBytes(StandardCharsets.UTF_8));
        verify(downlights, timeout(5_000)).handleUpdate(LutronCommandType.OUTPUT, "1", "40");
    }

    @Test
    void zoneThatNoDeviceClaimsIsReadAgainOnceItIsKnown() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        hub.write((PROCESSOR_DEVICES + PROCESSOR_ZONES).getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.getZoneStatus(1361));
        handler.handleCommand(new ChannelUID(bridge.getUID(), "command"), new StringType("marker"));

        assertEquals("marker", requests.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void ccoLevelIsSentAsOutputState() {
        LutronHandler cco = mock(LutronHandler.class);
        when(cco.getIntegrationId()).thenReturn(1361);
        handler.childHandlerInitialized(cco, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(PROCESSOR_ZONES);

        parser.handleMessage(ccoLevel("Closed"));
        verify(cco).handleUpdate(LutronCommandType.OUTPUT, "1", "100");
        parser.handleMessage(ccoLevel("Open"));
        verify(cco).handleUpdate(LutronCommandType.OUTPUT, "1", "0");
    }

    @Test
    void blindLevelAndTiltAreSentAsOutputUpdates() {
        LutronHandler blind = mock(LutronHandler.class);
        when(blind.getIntegrationId()).thenReturn(1361);
        handler.childHandlerInitialized(blind, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(PROCESSOR_ZONES);

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/1361/status","Level":60,"Tilt":25,"Zone":{"href":"/zone/1361"}}}}\
                """);
        verify(blind).handleUpdate(LutronCommandType.OUTPUT, "1", "60");
        verify(blind).handleUpdate(LutronCommandType.OUTPUT, "9", "25");

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/1361/status","Tilt":50,"Zone":{"href":"/zone/1361"}}}}\
                """);
        verify(blind).handleUpdate(LutronCommandType.OUTPUT, "9", "50");
        verify(blind, times(1)).handleUpdate(eq(LutronCommandType.OUTPUT), eq("1"), any());
    }

    @Test
    void colorTuningIsSentToTunableLights() {
        TunableLightHandler light = mock(TunableLightHandler.class);
        when(light.getIntegrationId()).thenReturn(1361);
        handler.childHandlerInitialized(light, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(PROCESSOR_ZONES);

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/1361/status","Level":100,"ColorTuningStatus":\
                {"HSVTuningLevel":{"Hue":120,"Saturation":100}},"Zone":{"href":"/zone/1361"}}}}\
                """);

        verify(light).handleUpdate(LutronCommandType.OUTPUT, "1", "100");
        ArgumentCaptor<ColorTuningStatus> status = ArgumentCaptor.forClass(ColorTuningStatus.class);
        verify(light).handleColorTuning(status.capture());
        assertEquals(120, status.getValue().hsvTuningLevel.hue);
    }

    @Test
    void tunableLightCommandsAreSentToTheZoneOfTheLight() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write((PROCESSOR_DEVICES + PROCESSOR_ZONES).getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.getZoneStatus(1361));

        handler.sendCommand(new TunableLightCommand(1361, Setting.LEVEL, zone -> "tune zone " + zone));
        awaitRequest(requests, "tune zone 1361");
        handler.sendCommand(new TunableLightCommand(1354, Setting.LEVEL, zone -> "tune zone " + zone));
        awaitRequest(requests, "tune zone 1377");
    }

    @Test
    void commandsForProcessorZonesWaitUntilTheConnectionHasReadTheZone() throws Exception {
        PipedOutputStream first = addConnection(false, new AtomicBoolean());
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream second = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        first.write((RA3_PROJECT + NO_BUTTON_GROUPS + PROCESSOR_ZONES + PROCESSOR_DEVICES)
                .getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);

        first.close();
        assertLostConnection();
        handler.sendCommand(new TunableLightCommand(1361, Setting.COLOR, zone -> "old color of zone " + zone));
        handler.sendCommand(new TunableLightCommand(1361, Setting.COLOR, zone -> "color of zone " + zone));
        handler.sendCommand(new TunableLightCommand(1361, Setting.WARM_DIM, zone -> "warm dim of zone " + zone));
        handler.sendCommand(new OutputCommand(TargetType.DIMMER, LutronOperation.EXECUTE, 1361,
                OutputCommand.ACTION_ZONELEVEL, 50, null, null));
        // Device 1354 claims this zone, so no Thing can address the zone by its own ID
        handler.sendCommand(new TunableLightCommand(1377, Setting.LEVEL, zone -> "level of zone " + zone));
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        second.write((RA3_PROJECT + NO_BUTTON_GROUPS + PROCESSOR_DEVICES).getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(), zoneCommandsUntilPing(requests));

        second.write(PROCESSOR_ZONES.getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, "color of zone 1361");
        awaitRequest(requests, "warm dim of zone 1361");
        awaitRequest(requests, Request.goToLevel(1361, 50));
        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(), zoneCommandsUntilPing(requests));
    }

    private static List<String> zoneCommandsUntilPing(BlockingQueue<String> requests) throws InterruptedException {
        List<String> commands = new ArrayList<>();
        String request;
        while (!Request.ping().equals(request = requests.poll(5, TimeUnit.SECONDS))) {
            assertNotNull(request, "Missing ping");
            if (request.contains("of zone") || request.contains("commandprocessor")) {
                commands.add(request);
            }
        }
        return commands;
    }

    @Test
    void openCloseStopZoneReportsItsStatusWithoutAPosition() {
        ShadeHandler cover = mock(ShadeHandler.class);
        when(cover.getIntegrationId()).thenReturn(1361);
        handler.childHandlerInitialized(cover, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        String statusWithoutLevel = zoneLevel(1361, 0).replace("\"Level\":0,", "");
        parser.handleMessage(PROCESSOR_ZONES);
        parser.handleMessage(statusWithoutLevel);
        verify(cover, never()).handleStatusWithoutPosition();

        parser.handleMessage(PROCESSOR_ZONES.replaceFirst("Dimmed", "OpenCloseStop"));
        assertEquals(Boolean.TRUE, handler.isPositionless(1361));
        parser.handleMessage(statusWithoutLevel);
        verify(cover).handleStatusWithoutPosition();

        parser.handleMessage(zoneLevel(1361, 100));
        verify(cover).handleUpdate(LutronCommandType.OUTPUT, "1", "100");
    }

    // Buttons 2 and 1 are listed out of order to show that the button number sets the order
    private static final String KEYPAD_EXPANDED = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleButtonGroupExpandedDefinition",\
            "StatusCode":"200 OK","Url":"/device/1409/buttongroup/expanded"},"Body":{"ButtonGroupsExpanded":[\
            {"href":"/buttongroup/1421","Parent":{"href":"/device/1409"},"Buttons":[\
            {"href":"/button/1425","ButtonNumber":2,"Name":"Button 2","Engraving":{"Text":"Off"},\
            "AssociatedLED":{"href":"/led/1415"}},\
            {"href":"/button/1422","ButtonNumber":1,"Name":"Button 1","Engraving":{"Text":"Welcome"},\
            "AssociatedLED":{"href":"/led/1414"}}]}]}}
            """;

    private static final String LED_ON = """
            {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"OneLEDStatus",\
            "StatusCode":"200 OK","Url":"/led/1415/status"},\
            "Body":{"LEDStatus":{"href":"/led/1415/status","LED":{"href":"/led/1415"},"State":"On"}}}\
            """;

    @Test
    void expandedButtonGroupsMapPressesAndLeds() {
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(1409);
        handler.childHandlerInitialized(keypad, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage(KEYPAD_EXPANDED);

        assertEquals(List.of(new LeapBridgeHandler.KeypadButton(1422, "Welcome", 1414),
                new LeapBridgeHandler.KeypadButton(1425, "Off", 1415)), handler.getKeypadButtons(1409));
        assertEquals(1425, handler.getButton(1409, 2));
        assertEquals(1415, handler.getLed(1409, 2));

        parser.handleMessage(buttonPress(1425));
        verify(keypad).handleUpdate(LutronCommandType.DEVICE, "2", "3");

        parser.handleMessage(LED_ON);
        verify(keypad).handleUpdate(LutronCommandType.DEVICE, "2", "9", "1");
    }

    @Test
    void keypadButtonsAreForgottenWhenTheBridgeChangesToAnotherProcessor() {
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(1409);
        handler.childHandlerInitialized(keypad, mock(Thing.class));
        handler.initialize();
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(KEYPAD_EXPANDED);
        assertEquals(1425, handler.getButton(1409, 2));

        Configuration changed = new Configuration(bridge.getConfiguration());
        changed.put("ipAddress", "127.0.0.2");
        when(bridge.getConfiguration()).thenReturn(changed);
        handler.thingUpdated(bridge);

        assertEquals(List.of(), handler.getKeypadButtons(1409));
        assertEquals(0, handler.getButton(1409, 2));
        parser.handleMessage(buttonPress(1425));
        parser.handleMessage(LED_ON);
        verify(keypad, never()).handleUpdate(any(), any(String[].class));
    }

    @Test
    void buttonsThatAreReadAgainAreNotSubscribedAgain() throws Exception {
        LeapKeypadHandler keypad = mock(LeapKeypadHandler.class);
        when(keypad.getIntegrationId()).thenReturn(1409);
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        handler.childHandlerInitialized(keypad, mock(Thing.class));
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        hub.write(KEYPAD_EXPANDED.getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.subscribeLedStatus(1415));
        verify(keypad, timeout(5_000)).buttonsChanged();
        // The buttons of another device follow, so that their subscription shows the repeated read was handled
        hub.write((KEYPAD_EXPANDED + KEYPAD_EXPANDED.replace("1409", "1500").replace("/button/1422", "/button/1600"))
                .getBytes(StandardCharsets.UTF_8));

        assertEquals(Request.subscribeButtonStatus(1600), requests.poll(5, TimeUnit.SECONDS));
        verify(keypad, times(1)).buttonsChanged();
    }

    @Test
    void processorReadsTheButtonsOfKeypadsAndPicos() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));
        requestsForProject(requests);

        hub.write("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
                "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":[\
                {"href":"/device/1354","DeviceType":"SunnataDimmer"},\
                {"href":"/device/1409","DeviceType":"SunnataKeypad"},\
                {"href":"/device/1488","DeviceType":"Pico3ButtonRaiseLower"}]}}
                """.getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.getExpandedButtonGroups(1409));
        awaitRequest(requests, Request.getExpandedButtonGroups(1488));
    }

    @Test
    void areaOccupancyIsSentToTheGroupOfTheArea() {
        OGroupHandler group = mock(OGroupHandler.class);
        when(group.getIntegrationId()).thenReturn(547);
        handler.childHandlerInitialized(group, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaStatus",\
                "StatusCode":"200 OK","Url":"/area/status"},"Body":{"AreaStatuses":[\
                {"href":"/area/3/status","CurrentScene":null},\
                {"href":"/area/547/status","OccupancyStatus":"Occupied","CurrentScene":null}]}}\
                """);

        verify(group).handleUpdate(LutronCommandType.GROUP, "3", "3");
        verify(group, times(1)).handleUpdate(any(), any(String[].class));
    }

    @Test
    void areaThatReportsUnknownOccupancyReachesOnlyItsOwnGroup() {
        // Shape of an Athena /area/status reply, where areas without sensors report Unknown
        OGroupHandler group = mock(OGroupHandler.class);
        when(group.getIntegrationId()).thenReturn(547);
        handler.childHandlerInitialized(group, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage("""
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"MultipleAreaStatus",\
                "StatusCode":"200 OK","Url":"/area/status"},"Body":{"AreaStatuses":[\
                {"href":"/area/3/status","Level":0,"OccupancyStatus":"Unknown"},\
                {"href":"/area/547/status","Level":0,"OccupancyStatus":"Unknown"}]}}\
                """);

        verify(group).handleUpdate(LutronCommandType.GROUP, "3", "255");
        verify(group, times(1)).handleUpdate(any(), any(String[].class));
    }

    @Test
    void processorSubscribesToAreaStatus() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.subscribeAreaStatus());
        assertTrue(handler.isProcessor());
        assertEquals(Request.getAreaStatuses(),
                String.valueOf(new GroupCommand(LutronOperation.QUERY, 547, GroupCommand.ACTION_GROUPSTATE, null)
                        .leapCommand(handler, null)));
    }

    private static final String VIRTUAL_BUTTONS = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleVirtualButtonDefinition",\
            "StatusCode":"200 OK","Url":"/virtualbutton"},"Body":{"VirtualButtons":[\
            {"href":"/virtualbutton/1","Name":"Movie Time","ButtonNumber":0,"IsProgrammed":true},\
            {"href":"/virtualbutton/2","Name":"Button 2","ButtonNumber":1,"IsProgrammed":false},\
            {"href":"/virtualbutton/3","ButtonNumber":2,"IsProgrammed":true}]}}\
            """;

    @Test
    void programmedVirtualButtonsNameTheirScenes() {
        VirtualKeypadHandler virtualKeypad = mock(VirtualKeypadHandler.class);
        when(virtualKeypad.getIntegrationId()).thenReturn(1);
        handler.childHandlerInitialized(virtualKeypad, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage(VIRTUAL_BUTTONS);

        assertEquals("Movie Time", handler.getSceneName(1));
        assertNull(handler.getSceneName(2));
        assertNull(handler.getSceneName(3));
        verify(virtualKeypad).sceneNamesChanged();

        // The same names again on a reconnect leave the virtual keypad alone
        parser.handleMessage(VIRTUAL_BUTTONS);
        verify(virtualKeypad, times(1)).sceneNamesChanged();
    }

    private static String ccoLevel(String level) {
        return """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/1361/status","CCOLevel":"%s","Zone":{"href":"/zone/1361"}}}}\
                """.formatted(level);
    }

    private static String zoneLevel(int zone, int level) {
        return """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/%d/status","Level":%d,"Zone":{"href":"/zone/%d"}}}}
                """.formatted(zone, level, zone);
    }

    @Test
    void processorReadsTheZonesOfEveryArea() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));
        requestsForProject(requests);

        hub.write("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleAreaDefinition",\
                "StatusCode":"200 OK","Url":"/area"},"Body":{"Areas":[{"href":"/area/3","Name":"Home"},\
                {"href":"/area/547","Name":"Primary Bath"}]}}
                """.getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.getAssociatedZones(3));
        awaitRequest(requests, Request.getAssociatedZones(547));
    }

    @Test
    void awayStatusUpdatesSmartAwayChannel() {
        LeapMessageParser parser = new LeapMessageParser(handler);
        ChannelUID smartAway = new ChannelUID(bridge.getUID(), "smartAway");

        parser.handleMessage(awayStatus("Enabled"));
        verify(callback).stateUpdated(smartAway, OnOffType.ON);

        parser.handleMessage(awayStatus("Disabled"));
        verify(callback).stateUpdated(smartAway, OnOffType.OFF);
    }

    private static String awayStatus(String enabledState) {
        return """
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"OneAwayStatus",\
                "StatusCode":"200 OK","Url":"/system/away/1/status"},"Body":{"AwayStatus":\
                {"href":"/system/away/1/status","EnabledState":"%s","ActiveState":"Inactive"}}}\
                """.formatted(enabledState);
    }

    @Test
    void smartAwayCommandsBeforeTheProjectAreIgnored() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        assertNull(handler.reportsBatteryLevels());

        ChannelUID smartAway = new ChannelUID(bridge.getUID(), "smartAway");
        handler.handleCommand(smartAway, OnOffType.ON);
        handler.handleCommand(smartAway, RefreshType.REFRESH);
        String marker = Request.getDevices();
        handler.handleCommand(new ChannelUID(bridge.getUID(), "command"), new StringType(marker));
        assertEquals(marker, requests.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void smartAwayCommandsAreSentToTheBridge() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));
        requestsForProject(requests);
        ChannelUID smartAway = new ChannelUID(bridge.getUID(), "smartAway");

        handler.handleCommand(smartAway, OnOffType.ON);
        awaitRequest(requests, Request.setAwayStatus(true));
        handler.handleCommand(smartAway, OnOffType.OFF);
        awaitRequest(requests, Request.setAwayStatus(false));
        handler.handleCommand(smartAway, RefreshType.REFRESH);
        awaitRequest(requests, Request.getAwayStatus());
        handler.handleCommand(smartAway, new StringType("ON"));
        handler.handleCommand(smartAway, RefreshType.REFRESH);
        assertEquals(Request.getAwayStatus(), requests.poll(5, TimeUnit.SECONDS));
    }

    @Test
    void batteryLevelsAreKeptAndSentToPicos() {
        PicoKeypadHandler pico = mock(PicoKeypadHandler.class);
        when(pico.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(pico, mock(Thing.class));
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(2);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage(
                """
                        {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                        "StatusCode":"200 OK","Url":"/device/status","ClientTag":"openhab-device-status-1"},"Body":{"DeviceStatuses":[\
                        {"href":"/device/1/status","Device":{"href":"/device/1"},"FailedTransfers":{"Count":0}},\
                        {"href":"/device/2/status","Device":{"href":"/device/2"},"BatteryStatus":{"LevelState":"Unknown"}},\
                        {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Low"}}]}}""");

        verify(pico).handleBatteryLevel("Low");
        assertEquals("Low", handler.getBatteryLevel(3));
        assertEquals("Unknown", handler.getBatteryLevel(2));
        assertEquals("Unknown", handler.getBatteryLevel(1));
        verify(dimmer, never()).handleUpdate(any(), any(String[].class));
    }

    @Test
    void picoThatAStatusListLeavesOutGetsAnUnknownLevel() {
        PicoKeypadHandler reported = mock(PicoKeypadHandler.class);
        when(reported.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(reported, mock(Thing.class));
        PicoKeypadHandler leftOut = mock(PicoKeypadHandler.class);
        when(leftOut.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(leftOut, mock(Thing.class));
        assertNull(handler.getBatteryLevel(4));

        new LeapMessageParser(handler).handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"openhab-device-status-1"},\
                "Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}}]}}""");

        verify(reported).handleBatteryLevel("Good");
        verify(reported, never()).handleBatteryLevel("Unknown");
        verify(leftOut).handleBatteryLevel("Unknown");
        assertEquals("Unknown", handler.getBatteryLevel(4));
    }

    @Test
    void picoThatALaterReadLeavesOutGetsAnUnknownLevel() {
        PicoKeypadHandler pico = mock(PicoKeypadHandler.class);
        when(pico.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(pico, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        String read = """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"openhab-device-status-%d"},\
                "Body":{"DeviceStatuses":[%s]}}""";
        parser.handleMessage(read.formatted(1,
                "{\"href\":\"/device/3/status\",\"Device\":{\"href\":\"/device/3\"},\"BatteryStatus\":{\"LevelState\":\"Good\"}}"));
        assertEquals("Good", handler.getBatteryLevel(3));

        // The next daily read reports the Pico without a battery level
        parser.handleMessage(read.formatted(2, "{\"href\":\"/device/3/status\",\"Device\":{\"href\":\"/device/3\"}}"));

        verify(pico).handleBatteryLevel("Unknown");
        assertEquals("Unknown", handler.getBatteryLevel(3));
    }

    @Test
    void batteryPushForOnePicoLeavesTheOtherPicosAsTheyAre() {
        PicoKeypadHandler changed = mock(PicoKeypadHandler.class);
        when(changed.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(changed, mock(Thing.class));
        PicoKeypadHandler other = mock(PicoKeypadHandler.class);
        when(other.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(other, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"openhab-device-status-1"},\
                "Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}},\
                {"href":"/device/4/status","Device":{"href":"/device/4"},"BatteryStatus":{"LevelState":"Good"}}]}}""");

        // A push for the subscription lists only the device that changed
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status"},"Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Low"}}]}}""");

        verify(changed).handleBatteryLevel("Low");
        verify(other, never()).handleBatteryLevel("Unknown");
        assertEquals("Good", handler.getBatteryLevel(4));
    }

    @Test
    void batteryLevelsAreForgottenWhenTheBridgeIsInitializedAgain() {
        new LeapMessageParser(handler).handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status"},"Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Low"}}]}}""");
        assertEquals("Low", handler.getBatteryLevel(3));

        handler.dispose();
        handler.initialize();

        assertNull(handler.getBatteryLevel(3));
    }

    @Test
    void batteryLevelsAndSystemTypeAreForgottenWhenTheConnectionIsLost() throws Exception {
        PipedOutputStream hub = startOnline(true, new AtomicBoolean());
        PicoKeypadHandler pico = mock(PicoKeypadHandler.class);
        when(pico.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(pico, mock(Thing.class));
        hub.write(PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));
        hub.write("""
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status"},"Body":{"DeviceStatuses":[\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Low"}}]}}
                """.getBytes(StandardCharsets.UTF_8));
        verify(pico, timeout(5_000)).handleBatteryLevel("Low");
        assertEquals("Low", handler.getBatteryLevel(3));
        assertEquals(Boolean.TRUE, handler.reportsBatteryLevels());

        addConnection(false, new AtomicBoolean());
        hub.close();
        assertLostConnection();

        assertNull(handler.getBatteryLevel(3));
        assertNull(handler.reportsBatteryLevels());
    }

    @Test
    void batteryLevelsAreReadAgainEveryDay() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        verify(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(24L), eq(24L), eq(TimeUnit.HOURS));

        Runnable batteryRead = batteryReads.poll(5, TimeUnit.SECONDS);
        assertNotNull(batteryRead);
        batteryRead.run();

        String request;
        do {
            request = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(request, "Missing the device status read");
        } while (!isDeviceStatusRead(request));
    }

    private static final String CASETA_DEVICES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":[\
            {"href":"/device/1","Name":"Smart Bridge 2","DeviceType":"SmartBridge"},\
            {"href":"/device/4","Name":"Den Lamp","DeviceType":"PlugInDimmer","LocalZones":[{"href":"/zone/2"}]}]}}
            """;

    // The bridge answers the read of its own device before the button groups and the full device list
    private static final String CASETA_STARTUP_RESPONSES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device?where=IsThisDevice:true"},"Body":{"Devices":[\
            {"href":"/device/1","Name":"Smart Bridge 2","DeviceType":"SmartBridge","IsThisDevice":true}]}}
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            """ + CASETA_DEVICES;

    // An empty answer to the read of the bridge's own device must not count as the full device list
    private static final String CASETA_EMPTY_SELF_STARTUP_RESPONSES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device?where=IsThisDevice:true"},"Body":{"Devices":[]}}
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            """ + CASETA_DEVICES;

    // A bridge with no paired devices lists only itself, in its own read and in the full device list
    private static final String HUB_ONLY_STARTUP_RESPONSES = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device?where=IsThisDevice:true"},"Body":{"Devices":[\
            {"href":"/device/1","Name":"Smart Bridge 2","DeviceType":"SmartBridge","IsThisDevice":true}]}}
            {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
            "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":[\
            {"href":"/device/1","Name":"Smart Bridge 2","DeviceType":"SmartBridge","IsThisDevice":true}]}}
            """;

    @ParameterizedTest
    @ValueSource(strings = { CASETA_STARTUP_RESPONSES, CASETA_EMPTY_SELF_STARTUP_RESPONSES })
    void casetaBridgeGoesOnlineOnlyOnceItKnowsTheZonesOfItsDevices(String startupResponses) throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        // A dimmer queries its level as soon as the bridge goes online
        AtomicReference<ThingStatusInfo> status = new AtomicReference<>(
                new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(bridge.getStatusInfo()).thenAnswer(invocation -> status.get());
        doAnswer(invocation -> {
            ThingStatusInfo info = invocation.getArgument(1);
            status.set(info);
            statuses.add(info);
            if (info.getStatus() == ThingStatus.ONLINE) {
                handler.sendCommand(new OutputCommand(TargetType.DIMMER, LutronOperation.QUERY, 4,
                        OutputCommand.ACTION_ZONELEVEL, (Number) null, null, null));
            }
            return null;
        }).when(callback).statusUpdated(any(), any());
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());

        hub.write(startupResponses.getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.getZoneStatus(2));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void bridgeWithoutPairedDevicesGoesOnline() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());

        hub.write(HUB_ONLY_STARTUP_RESPONSES.getBytes(StandardCharsets.UTF_8));

        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void zoneMapsOfAnEarlierConnectionReachNoChild() {
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        handler.initialize();
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(CASETA_DEVICES);

        // After an edit that points the bridge to another processor, zone 2 can belong to a different device
        handler.dispose();
        handler.initialize();
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/2/status","Level":30,"Zone":{"href":"/zone/2"}}}}""");

        verify(dimmer, never()).handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(), "30");
    }

    @Test
    void outputCommandDuringReconnectGoesToTheZoneOfTheNewDeviceList() throws Exception {
        PipedOutputStream first = addConnection(false, new AtomicBoolean());
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));
        startCaseta(first);

        first.close();
        assertLostConnection();
        handler.sendCommand(setLevel(75));

        assertOnlyLevelRequestAfterRenumbering(recovered, recoveredRequests);
    }

    @Test
    void outputCommandWhoseWriteFailedGoesToTheZoneOfTheNewDeviceList() throws Exception {
        AtomicBoolean failWrites = new AtomicBoolean();
        PipedOutputStream first = addConnection(false, failWrites);
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));
        startCaseta(first);

        failWrites.set(true);
        handler.sendCommand(setLevel(75));
        assertLostConnection();

        assertOnlyLevelRequestAfterRenumbering(recovered, recoveredRequests);
    }

    @Test
    void outputCommandWhoseWriteFailedLateDoesNotFollowANewerOne() throws Exception {
        String oldLevel = Request.goToLevel(2, 25);
        CompletableFuture<Thread> oldSender = new CompletableFuture<>();
        CountDownLatch failOldWrite = new CountDownLatch(1);
        PipedOutputStream first = addConnection(false, new OutputStream() {
            @Override
            public void write(int value) {
            }

            @Override
            public void write(byte @Nullable [] bytes, int offset, int length) throws IOException {
                if (bytes != null
                        && (oldLevel + "\n").equals(new String(bytes, offset, length, StandardCharsets.UTF_8))) {
                    oldSender.complete(Thread.currentThread());
                    awaitThroughInterrupt(failOldWrite);
                    throw new IOException("Write failed after the next connection started");
                }
            }
        });
        BlockingQueue<String> recoveredRequests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(recoveredRequests));
        startCaseta(first);
        handler.sendCommand(setLevel(25));
        Thread sender = oldSender.get(5, TimeUnit.SECONDS);

        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        recovered.write(CASETA_STARTUP_RESPONSES.getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        handler.sendCommand(setLevel(75));
        awaitRequest(recoveredRequests, Request.goToLevel(2, 75));
        failOldWrite.countDown();
        sender.join(5000);
        assertFalse(sender.isAlive());

        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(), commandsUntilPing(recoveredRequests));
    }

    /** Waits like a socket write, which an interrupt does not end. */
    private static void awaitThroughInterrupt(CountDownLatch latch) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (latch.getCount() > 0 && System.nanoTime() < deadline) {
            try {
                latch.await(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // The disconnect interrupts the sender
            }
        }
    }

    /** Connects again, to a system where a project transfer moved device 4 from zone 2 to zone 7. */
    private void assertOnlyLevelRequestAfterRenumbering(PipedOutputStream hub, BlockingQueue<String> requests)
            throws Exception {
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        // The sender is past the queued command once it sends a request queued later
        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(), commandsUntilPing(requests));

        hub.write(CASETA_STARTUP_RESPONSES.replace("/zone/2", "/zone/7").getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(Request.goToLevel(7, 75)), commandsUntilPing(requests));
    }

    @Test
    void outputCommandDuringAnEditOfTheBridgeLabelIsSent() throws Exception {
        PipedOutputStream first = addConnection(false, new AtomicBoolean());
        BlockingQueue<String> nextRequests = new LinkedBlockingQueue<>();
        PipedOutputStream next = addConnection(false, recordRequests(nextRequests));
        startCaseta(first);

        handler.dispose();
        handler.sendCommand(setLevel(75));
        startCaseta(next);

        awaitRequest(nextRequests, Request.goToLevel(2, 75));
    }

    @Test
    void commandsDuringAChangeToAnotherProcessorAreNotSent() throws Exception {
        PipedOutputStream first = addConnection(false, new AtomicBoolean());
        BlockingQueue<String> nextRequests = new LinkedBlockingQueue<>();
        PipedOutputStream next = addConnection(false, recordRequests(nextRequests));
        startCaseta(first);
        new LeapMessageParser(handler).handleMessage(KEYPAD_BUTTON_GROUPS);
        DeviceCommand press = new DeviceCommand(TargetType.KEYPAD, LutronOperation.EXECUTE, 5, 1, 1,
                DeviceCommand.ACTION_PRESS, null);

        Configuration changed = new Configuration(bridge.getConfiguration());
        changed.put("ipAddress", "127.0.0.2");
        // initialize() reads the configuration after dispose(), so these commands arrive between the two
        when(bridge.getConfiguration()).thenAnswer(invocation -> {
            handler.sendCommand(setLevel(75));
            handler.sendCommand(press);
            return changed;
        });
        handler.thingUpdated(bridge);
        // The buttons of the new processor are not known yet
        handler.sendCommand(press);
        connectCaseta(next);
        handler.sendCommand(new LeapCommand(Request.ping()));

        assertEquals(List.of(), commandsUntilPing(nextRequests));
    }

    @Test
    void processorWithoutOtherDevicesGoesOnline() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.getDevices(false));

        hub.write("""
                {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
                {"CommuniqueType":"ReadResponse","Header":{"Url":"/device?where=IsThisDevice:false",\
                "StatusCode":"204 NoContent"}}
                """.getBytes(StandardCharsets.UTF_8));

        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void childIsFoundByItsNewIntegrationIdAfterAnEdit() {
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        // An edit of the child Thing changes its ID, and openHAB does not notify the bridge handler
        when(dimmer.getIntegrationId()).thenReturn(4);

        reportZoneLevel();

        verify(dimmer).handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(), "30");
    }

    @Test
    void lateDisposalOfAnEarlierHandlerKeepsTheNewOne() {
        LutronHandler earlier = mock(LutronHandler.class);
        when(earlier.getIntegrationId()).thenReturn(4);
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(earlier, mock(Thing.class));
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        handler.childHandlerDisposed(earlier, mock(Thing.class));

        reportZoneLevel();

        verify(dimmer).handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(), "30");
        verify(earlier, never()).handleUpdate(any(), any(String[].class));
    }

    private void reportZoneLevel() {
        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(CASETA_DEVICES);
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/2/status","Level":30,"Zone":{"href":"/zone/2"}}}}""");
    }

    private OutputCommand setLevel(int level) {
        return new OutputCommand(TargetType.SWITCH, LutronOperation.EXECUTE, 4, OutputCommand.ACTION_ZONELEVEL, level,
                null, null);
    }

    /** Collects the requests that operate a zone or a button, up to the next ping. */
    private List<String> commandsUntilPing(BlockingQueue<String> requests) throws InterruptedException {
        List<String> found = new ArrayList<>();
        while (true) {
            String request = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(request, "Missing ping");
            if (Request.ping().equals(request)) {
                return found;
            }
            if (request.contains("/commandprocessor")) {
                found.add(request);
            }
        }
    }

    private void startCaseta(PipedOutputStream hub) throws Exception {
        handler.initialize();
        connectCaseta(hub);
    }

    private void connectCaseta(PipedOutputStream hub) throws Exception {
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        hub.write(CASETA_STARTUP_RESPONSES.getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    void childrenStayRegisteredWhenTheBridgeAloneIsInitializedAgain() {
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));

        // Editing the bridge Thing, for example its label, disposes and initializes the bridge handler but not its
        // children, so they do not register again
        handler.initialize();
        handler.dispose();
        handler.initialize();

        LeapMessageParser parser = new LeapMessageParser(handler);
        parser.handleMessage(CASETA_DEVICES);
        parser.handleMessage("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/2/status","Level":30,"Zone":{"href":"/zone/2"}}}}""");
        verify(dimmer).handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(), "30");
    }

    @Test
    void buttonsOfEveryButtonGroupAreMappedToTheirDevice() {
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(5);
        handler.childHandlerInitialized(keypad, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage(KEYPAD_BUTTON_GROUPS);

        assertEquals(101, handler.getButton(5, 1));
        assertEquals(104, handler.getButton(5, 4));
        parser.handleMessage(buttonPress(103));
        verify(keypad).handleUpdate(LutronCommandType.DEVICE, "3", String.valueOf(DeviceCommand.ACTION_PRESS));
    }

    @Test
    void unknownButtonEventIsIgnored() {
        LutronHandler keypad = mock(LutronHandler.class);
        when(keypad.getIntegrationId()).thenReturn(5);
        handler.childHandlerInitialized(keypad, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);

        parser.handleMessage(KEYPAD_BUTTON_GROUPS);
        parser.handleMessage(buttonPress(999));

        verify(keypad, never()).handleUpdate(any(), any(String[].class));
    }

    /**
     * A read of /device/status, which carries a tag of its own each time.
     */
    private static boolean isDeviceStatusRead(String request) {
        JsonObject json = JsonParser.parseString(request).getAsJsonObject();
        JsonObject header = json.getAsJsonObject("Header");
        return "ReadRequest".equals(json.get("CommuniqueType").getAsString())
                && "/device/status".equals(header.get("Url").getAsString()) && header.has("ClientTag")
                && header.get("ClientTag").getAsString().startsWith(Request.DEVICE_STATUS_TAG_PREFIX);
    }

    private static String buttonPress(int button) {
        return """
                {"CommuniqueType":"SubscribeResponse","Header":{"MessageBodyType":"OneButtonStatusEvent"},\
                "Body":{"ButtonStatus":{"Button":{"href":"/button/%d"},"ButtonEvent":{"EventType":"Press"}}}}\
                """.formatted(button);
    }

    @Test
    void certificateValidationIsOnByDefault() {
        assertTrue(new LeapBridgeConfig().certValidate);
    }

    @Test
    void keepaliveIsScheduledEveryMinuteByDefault() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        verify(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(1L), eq(1L), eq(TimeUnit.MINUTES));
    }

    @Test
    void handshakeFailureDirectsUserToLog() throws IOException {
        SSLSocket socket = mock(SSLSocket.class);
        doThrow(new SSLHandshakeException("Certificate validation failed")).when(socket).startHandshake();
        sockets.add(socket);
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);

        nextTask(0, TimeUnit.MINUTES).command().run();

        assertEquals("Error opening SSL connection. Check log.",
                assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR).getDescription());
        nextTask(2, TimeUnit.MINUTES);
    }

    private void finishPicoInitialization(PipedOutputStream hub, BlockingQueue<String> requests) throws Exception {
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.getButtonGroups());
        hub.write(PICO_DEFINITIONS.getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.subscribeButtonStatus(5));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    private void awaitRequest(BlockingQueue<String> requests, String expected) throws InterruptedException {
        String request;
        do {
            request = requests.poll(5, TimeUnit.SECONDS);
            assertNotNull(request, () -> "Missing LEAP request " + expected);
        } while (!expected.equals(request));
    }

    private OutputStream recordRequests(BlockingQueue<String> requests) {
        return new OutputStream() {
            @Override
            public void write(int value) {
                fail("Expected the LEAP writer to flush a complete request");
            }

            @Override
            public void write(byte @Nullable [] bytes, int offset, int length) {
                assertNotNull(bytes);
                new String(bytes, offset, length, StandardCharsets.UTF_8).lines().forEach(requests::add);
            }
        };
    }

    @Test
    void reconnectsWhenHeartbeatGetsNoReply() throws IOException, InterruptedException {
        startOnline(false, new AtomicBoolean());
        PipedOutputStream recovered = addConnection(false, new AtomicBoolean());
        Runnable heartbeat = heartbeats.poll(5, TimeUnit.SECONDS);
        assertNotNull(heartbeat);
        heartbeat.run();

        nextTask(30, TimeUnit.SECONDS).command().run();

        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        heartbeat.run();
        assertTrue(tasks.isEmpty());
        finishInitialization(recovered);
    }

    @Test
    void disposalCancelsPendingReconnect() throws IOException {
        PipedOutputStream first = startOnline(false, new AtomicBoolean());
        first.close();
        assertLostConnection();
        ScheduledTask reconnect = nextTask(0, TimeUnit.MINUTES);
        handler.dispose();
        verify(reconnect.future()).cancel(true);

        // A task already dispatched by the scheduler can still enter the handler.
        reconnect.command().run();

        assertTrue(tasks.isEmpty());
        assertTrue(statuses.isEmpty());
    }

    private PipedOutputStream startOnline(boolean failOnEof, AtomicBoolean failWrites) throws IOException {
        PipedOutputStream hub = addConnection(failOnEof, failWrites);
        start(hub);
        return hub;
    }

    private void start(PipedOutputStream hub) throws IOException {
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        finishInitialization(hub);
    }

    private PipedOutputStream addConnection(boolean failOnEof, AtomicBoolean failWrites) throws IOException {
        return addConnection(failOnEof, new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                if (failWrites.get()) {
                    throw new IOException("Connection reset");
                }
            }
        });
    }

    private PipedOutputStream addConnection(boolean failOnEof, OutputStream output) throws IOException {
        PipedOutputStream hub = new PipedOutputStream();
        PipedInputStream input = new PipedInputStream(hub) {
            @Override
            public synchronized int read(byte @Nullable [] bytes, int offset, int length) throws IOException {
                int count = super.read(bytes, offset, length);
                if (count == -1 && failOnEof) {
                    throw new IOException("Connection reset");
                }
                return count;
            }
        };
        SSLSocket socket = mock(SSLSocket.class);
        when(socket.getInputStream()).thenReturn(input);
        when(socket.getOutputStream()).thenReturn(output);
        doAnswer(invocation -> {
            input.close();
            hub.close();
            return null;
        }).when(socket).close();
        sockets.add(socket);
        return hub;
    }

    private void finishInitialization(PipedOutputStream hub) throws IOException {
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        hub.write(INITIALIZATION_RESPONSES.getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    private void assertLostConnection() {
        ThingStatusInfo status = assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.connection-lost", status.getDescription());
    }

    private ThingStatusInfo assertStatus(ThingStatus expectedStatus, ThingStatusDetail expectedDetail) {
        try {
            ThingStatusInfo status = statuses.poll(5, TimeUnit.SECONDS);
            assertNotNull(status);
            assertEquals(expectedStatus, status.getStatus());
            assertEquals(expectedDetail, status.getStatusDetail());
            return status;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private ScheduledTask nextTask(long delay, TimeUnit unit) {
        try {
            ScheduledTask task = tasks.poll(5, TimeUnit.SECONDS);
            assertNotNull(task);
            assertEquals(delay, task.delay());
            assertEquals(unit, task.unit());
            return task;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private record ScheduledTask(Runnable command, long delay, TimeUnit unit, ScheduledFuture<?> future) {
    }
}
