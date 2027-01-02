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
import org.openhab.binding.lutron.internal.config.LeapBridgeConfig;
import org.openhab.binding.lutron.internal.protocol.DeviceCommand;
import org.openhab.binding.lutron.internal.protocol.OutputCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapCommand;
import org.openhab.binding.lutron.internal.protocol.leap.LeapMessageParser;
import org.openhab.binding.lutron.internal.protocol.leap.Request;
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
 * @author Christopher Smith - Button group mapping, processor detection, Smart Away and battery tests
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
    private static final String UNREADABLE_PROJECT_RESPONSE = """
            {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneProjectDefinition"},"Body":{"Project":[]}}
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
        assertTrue(sent.contains(Request.getDevices(true)));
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
    @ValueSource(strings = { UNREADABLE_PROJECT_RESPONSE,
            "{\"CommuniqueType\":\"ReadResponse\",\"Header\":{\"Url\":\"/project\"}}\n" })
    void unreadableProjectOnTheFirstConnectionIsReportedAndRetried(String response) throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());

        hub.write(response.getBytes(StandardCharsets.UTF_8));

        assertEquals("@text/offline.communication-error-project-unreadable",
                assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR).getDescription());
        nextTask(2, TimeUnit.MINUTES);
    }

    @Test
    void projectWithoutAProductTypeIsNotAKnownBridgeType() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("\"ProductType\":\"Lutron Caseta Project\",", "")
                .getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.subscribeOccupancyGroupStatus());

        hub.write(UNREADABLE_PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));

        assertEquals("@text/offline.communication-error-project-unreadable",
                assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR).getDescription());
    }

    @Test
    void unreadableProjectAfterAReadableOneKeepsTheBridgeType() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));
        awaitRequest(requests, Request.subscribeOccupancyGroupStatus());

        hub.write(UNREADABLE_PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.getDevices(true));
        awaitRequest(requests, Request.getDevices(false));
        awaitRequest(requests, Request.subscribeZoneStatus());
    }

    @Test
    void unreadableProjectAfterAReconnectStillReadsSmartAwayAndBattery() throws Exception {
        BlockingQueue<String> firstRequests = new LinkedBlockingQueue<>();
        PipedOutputStream first = addConnection(false, recordRequests(firstRequests));
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream recovered = addConnection(false, recordRequests(requests));
        startCaseta(first);
        first.write(PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));
        // Requests still queued when the connection ends would be sent on the next one
        requestsForProject(firstRequests);
        first.close();
        assertLostConnection();
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        assertNull(handler.reportsBatteryLevels());

        recovered.write(UNREADABLE_PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));

        List<String> sent = requestsForProject(requests);
        assertTrue(sent.contains(Request.subscribeAwayStatus()));
        assertTrue(sent.contains(Request.subscribeDeviceStatus()));
        assertTrue(sent.stream().anyMatch(LeapBridgeHandlerTest::isDeviceStatusRead));
        assertEquals(Boolean.TRUE, handler.reportsBatteryLevels());
    }

    @Test
    void projectWithoutAProductTypeKeepsTheTypeReadEarlier() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());
        hub.write(PROJECT_RESPONSE.replace("Lutron Caseta Project", "Lutron RadioRA 3 Project")
                .getBytes(StandardCharsets.UTF_8));
        requestsForProject(requests);

        hub.write(PROJECT_RESPONSE.replace("\"ProductType\":\"Lutron Caseta Project\",", "")
                .getBytes(StandardCharsets.UTF_8));

        List<String> sent = requestsForProject(requests);
        assertTrue(sent.contains(Request.subscribeZoneStatus()));
        assertFalse(sent.contains(Request.subscribeAwayStatus()));
        assertEquals(Boolean.FALSE, handler.reportsBatteryLevels());
    }

    @Test
    void aChangeToAnotherProcessorForgetsTheBridgeType() throws Exception {
        BlockingQueue<String> firstRequests = new LinkedBlockingQueue<>();
        PipedOutputStream first = addConnection(false, recordRequests(firstRequests));
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream next = addConnection(false, recordRequests(requests));
        startCaseta(first);
        first.write(PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));
        requestsForProject(firstRequests);

        Configuration changed = new Configuration(bridge.getConfiguration());
        changed.put("ipAddress", "127.0.0.2");
        when(bridge.getConfiguration()).thenReturn(changed);
        handler.thingUpdated(bridge);
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        awaitRequest(requests, Request.getProject());
        next.write(UNREADABLE_PROJECT_RESPONSE.getBytes(StandardCharsets.UTF_8));

        assertEquals("@text/offline.communication-error-project-unreadable",
                assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR).getDescription());
    }

    @Test
    void outputCommandsAreNotHeldAfterAnUnreadableDeviceList() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        nextTask(0, TimeUnit.MINUTES).command().run();
        assertStatus(ThingStatus.OFFLINE, ThingStatusDetail.NONE);
        hub.write("""
                {"CommuniqueType":"ReadResponse","Header":{"Url":"/buttongroup","StatusCode":"204 NoContent"}}
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceDefinition",\
                "StatusCode":"200 OK","Url":"/device"},"Body":{"Devices":{}}}
                """.getBytes(StandardCharsets.UTF_8));
        assertStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        handler.sendCommand(setLevel(75));
        handler.sendCommand(new LeapCommand(Request.ping()));
        assertEquals(List.of(), commandsUntilPing(requests));

        // A discovery scan can read the list much later
        LutronHandler dimmer = mock(LutronHandler.class);
        when(dimmer.getIntegrationId()).thenReturn(4);
        handler.childHandlerInitialized(dimmer, mock(Thing.class));
        hub.write((CASETA_DEVICES + """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneZoneStatus","StatusCode":"200 OK"},\
                "Body":{"ZoneStatus":{"href":"/zone/2/status","Level":30,"Zone":{"href":"/zone/2"}}}}
                """).getBytes(StandardCharsets.UTF_8));
        verify(dimmer, timeout(5_000)).handleUpdate(LutronCommandType.OUTPUT, OutputCommand.ACTION_ZONELEVEL.toString(),
                "30");
        handler.sendCommand(new LeapCommand(Request.ping()));

        assertEquals(List.of(), commandsUntilPing(requests));
    }

    @Test
    void anUnreadableStatusListKeepsTheBatteryLevels() {
        PicoKeypadHandler pico = mock(PicoKeypadHandler.class);
        when(pico.getIntegrationId()).thenReturn(3);
        handler.childHandlerInitialized(pico, mock(Thing.class));
        LeapMessageParser parser = new LeapMessageParser(handler);
        String read = """
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"MultipleDeviceStatus",\
                "StatusCode":"200 OK","Url":"/device/status","ClientTag":"openhab-device-status-%d"},\
                "Body":{%s}}""";
        // An entry that cannot be read does not hide the ones after it
        parser.handleMessage(read.formatted(1, """
                "DeviceStatuses":[null,{"Device":[]},\
                {"href":"/device/3/status","Device":{"href":"/device/3"},"BatteryStatus":{"LevelState":"Good"}}]"""));
        assertEquals("Good", handler.getBatteryLevel(3));

        parser.handleMessage(read.formatted(2, "\"DeviceStatuses\":{}"));
        parser.handleMessage(read.formatted(3, ""));

        assertEquals("Good", handler.getBatteryLevel(3));
        verify(pico, never()).handleBatteryLevel("Unknown");
    }

    @Test
    void processorProjectWithoutMasterDeviceListStillReadsTheProcessor() throws Exception {
        BlockingQueue<String> requests = new LinkedBlockingQueue<>();
        PipedOutputStream hub = addConnection(false, recordRequests(requests));
        handler.initialize();
        nextTask(0, TimeUnit.MINUTES).command().run();
        awaitRequest(requests, Request.getProject());

        // The processor's device list leaves out the processor, so without this request it is never discovered
        hub.write("""
                {"CommuniqueType":"ReadResponse","Header":{"MessageBodyType":"OneProjectDefinition"},\
                "Body":{"Project":{"ProductType":"Lutron RadioRA 3 Project"}}}
                """.getBytes(StandardCharsets.UTF_8));

        awaitRequest(requests, Request.getDevices(true));
        awaitRequest(requests, Request.getDevices(false));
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
        // The full device list already holds the bridge, and the master device list here is empty
        assertFalse(sent.contains(Request.getDevices(true)));
        assertFalse(sent.contains(Request.subscribeZoneStatus()));
        assertTrue(sent.contains(Request.subscribeAwayStatus()));
        assertTrue(sent.contains(Request.subscribeDeviceStatus()));
        assertTrue(sent.stream().anyMatch(LeapBridgeHandlerTest::isDeviceStatusRead));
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
