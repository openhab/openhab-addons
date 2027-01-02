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
package org.openhab.binding.tailwind.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tailwind.internal.FakeController;
import org.openhab.binding.tailwind.internal.FakeController.Answer;
import org.openhab.binding.tailwind.internal.FakeController.Received;
import org.openhab.binding.tailwind.internal.api.TailwindUdpReceiver;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.RefreshType;

/**
 * Tests for {@link TailwindHandler}.
 *
 * @author Christopher Smith - Initial contribution
 * @author Leo Siepel - Cover late notification registration after reinitialization
 */
@NonNullByDefault
public class TailwindHandlerTest {
    private static final int WAIT_MS = 20000;
    private static final ThingUID THING_UID = new ThingUID("tailwind", "iq3", "test");

    private final FakeController controller = new FakeController();
    private final NetworkAddressService networkAddressService = mock(NetworkAddressService.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private final TailwindUdpReceiver udpReceiver = new TailwindUdpReceiver();

    private TailwindHandler handler = newHandler(Map.of("hostname", "127.0.0.1", "token", "123456"));

    private TailwindHandler newHandler(Map<String, Object> config) {
        return newHandler(config, Map.of());
    }

    private TailwindHandler newHandler(Map<String, Object> config, Map<String, String> properties) {
        List<Channel> channels = new ArrayList<>();
        for (String id : List.of("night-mode", "led-brightness", "rssi", "server-monitor", "command")) {
            channels.add(ChannelBuilder.create(new ChannelUID(THING_UID, "controller", id)).build());
        }
        for (int door = 1; door <= 3; door++) {
            for (String id : List.of("status", "control", "locked", "disabled")) {
                channels.add(ChannelBuilder.create(new ChannelUID(THING_UID, "door" + door, id)).build());
            }
        }
        Thing thing = ThingBuilder.create(new ThingTypeUID("tailwind", "iq3"), THING_UID).withChannels(channels)
                .withConfiguration(new Configuration(config)).withProperties(properties).build();
        TailwindHandler newHandler = new TailwindHandler(thing, controller.httpClient, networkAddressService,
                udpReceiver);
        newHandler.setCallback(callback);
        return newHandler;
    }

    @BeforeEach
    public void setUp() {
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("127.0.0.1");
        doAnswer(invocation -> {
            Thing thing = invocation.getArgument(0);
            thing.setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
        udpReceiver.stop();
    }

    private static ChannelUID channel(String group, String id) {
        return new ChannelUID(THING_UID, group, id);
    }

    private void verifyStatus(ThingStatus status, ThingStatusDetail detail) {
        verify(callback, timeout(WAIT_MS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == status && info.getStatusDetail() == detail));
    }

    private void initializeOnline() {
        handler.initialize();
        verifyStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);
        // The states of the first status follow the status update, and the registration for reports follows them
        verify(callback, timeout(WAIT_MS)).stateUpdated(eq(channel("door2", "disabled")), any());
        awaitAtLeast("notify_url", 1);
    }

    private void awaitRequests(String name, int count) {
        awaitAtLeast(name, count);
        assertEquals(count, controller.requestsNamed(name).size(), name + " requests");
    }

    private void awaitAtLeast(String name, int count) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (controller.requestsNamed(name).size() < count && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(controller.requestsNamed(name).size() >= count, name + " requests");
    }

    private int notificationPort() {
        String url = controller.requestsNamed("notify_url").get(0).value().get("url").getAsString();
        return Integer.parseInt(url.substring(url.indexOf(':') + 1));
    }

    private static void sendReport(int port, String report) throws Exception {
        byte[] data = report.getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(new DatagramPacket(data, data.length, InetAddress.getLoopbackAddress(), port));
        }
    }

    @Test
    public void goesOnlineRegistersForReportsAndPublishesTheStatus() {
        initializeOnline();

        Received notify = controller.requestsNamed("notify_url").get(0);
        assertTrue(notify.value().get("url").getAsString().startsWith("127.0.0.1:"));
        assertEquals("udp", notify.value().get("proto").getAsString());

        verify(callback).stateUpdated(channel("controller", "night-mode"), OnOffType.OFF);
        verify(callback).stateUpdated(channel("controller", "led-brightness"), PercentType.HUNDRED);
        verify(callback).stateUpdated(channel("controller", "rssi"), new QuantityType<>(-31, Units.DECIBEL_MILLIWATTS));
        verify(callback).stateUpdated(channel("controller", "server-monitor"), OnOffType.ON);
        verify(callback).stateUpdated(channel("door1", "status"), new StringType("open"));
        verify(callback).stateUpdated(channel("door1", "control"), new StringType("open"));
        verify(callback).stateUpdated(channel("door2", "status"), new StringType("close"));
        verify(callback).stateUpdated(channel("door2", "locked"), OnOffType.ON);
        verify(callback).stateUpdated(channel("door2", "disabled"), OnOffType.OFF);

        Thing thing = handler.getThing();
        assertEquals("30aea4801880", thing.getProperties().get(Thing.PROPERTY_MAC_ADDRESS));
        assertEquals("10.80", thing.getProperties().get(Thing.PROPERTY_FIRMWARE_VERSION));
        assertEquals("iQ3", thing.getProperties().get(Thing.PROPERTY_MODEL_ID));
    }

    @Test
    public void everyStatusRequestRegistersForReportsAgain() {
        initializeOnline();
        int port = notificationPort();

        // For example after the controller rebooted and forgot the address
        handler.poll();

        awaitRequests("notify_url", 2);
        String url = controller.requestsNamed("notify_url").get(1).value().get("url").getAsString();
        assertEquals("127.0.0.1:" + port, url);
    }

    @Test
    public void onlyConnectedDoorsKeepTheirChannels() {
        initializeOnline();

        Thing thing = handler.getThing();
        assertNotNull(thing.getChannel(channel("door1", "status")));
        assertNotNull(thing.getChannel(channel("door2", "status")));
        assertNull(thing.getChannel(channel("door3", "status")));
        assertEquals(5 + 2 * 4, thing.getChannels().size());
    }

    @Test
    public void missingHostnameOrTokenIsAConfigurationError() {
        handler = newHandler(Map.of("token", "123456"));
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertEquals("@text/offline.conf-error.no-hostname", handler.getThing().getStatusInfo().getDescription());

        handler = newHandler(Map.of("hostname", "127.0.0.1"));
        handler.initialize();
        assertEquals("@text/offline.conf-error.no-token", handler.getThing().getStatusInfo().getDescription());
        assertTrue(controller.requests.isEmpty());
    }

    @Test
    public void rejectedTokenIsAConfigurationError() {
        controller.answerAllWith(400, FakeController.TOKEN_FAIL);

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertEquals("@text/offline.conf-error.token-rejected", handler.getThing().getStatusInfo().getDescription());
    }

    @Test
    public void unreachableControllerIsACommunicationError() {
        controller.setUnreachable(true);

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    public void interruptedStatusRequestLeavesTheStatusAlone() {
        initializeOnline();
        clearInvocations(callback);
        controller.setInterrupted(true);

        handler.poll();

        assertTrue(Thread.interrupted(), "the interruption must be kept");
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void withoutPrimaryAddressTheAddressTowardsTheControllerIsUsed() {
        when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn(null);
        handler = newHandler(Map.of("hostname", "127.0.0.1", "token", "123456"));

        initializeOnline();

        String url = controller.requestsNamed("notify_url").get(0).value().get("url").getAsString();
        assertTrue(url.startsWith("127.0.0.1:"), url);
    }

    @Test
    public void hostnameWithUrlPartsIsAConfigurationError() {
        handler = newHandler(Map.of("hostname", "http://192.168.1.50/json", "token", "123456"));

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR);
        assertEquals("@text/offline.conf-error.invalid-hostname", handler.getThing().getStatusInfo().getDescription());
        assertTrue(controller.requests.isEmpty());
    }

    @Test
    public void lastKnownAddressIsUsedWhenTheHostNameCannotBeResolved() {
        // .invalid names never resolve
        handler = newHandler(Map.of("hostname", "tailwind-30aea4801880.invalid", "token", "123456"),
                Map.of("ipAddress", "192.168.1.77"));

        initializeOnline();

        assertEquals("http://192.168.1.77/json", controller.requests.get(0).url());
    }

    @Test
    public void doorCommandsAreSentWithThePartialOpenTimeOfTheDoor() {
        handler = newHandler(Map.of("hostname", "127.0.0.1", "token", "123456", "door2PartialOpenTime", 4.5));
        initializeOnline();

        handler.handleCommand(channel("door1", "control"), new StringType("close"));
        handler.handleCommand(channel("door2", "control"), new StringType("partial"));

        awaitRequests("door_op", 2);
        List<String> values = controller.requestsNamed("door_op").stream().map(r -> r.value().toString()).sorted()
                .toList();
        assertEquals(List.of("{\"door_idx\":0,\"cmd\":\"close\"}",
                "{\"door_idx\":1,\"cmd\":\"open\",\"partial_time\":4500}"), values);
    }

    @Test
    public void removingTheThingStopsTheStatusReports() throws Exception {
        CountDownLatch releaseRegistration = new CountDownLatch(1);
        controller.answerWith(received -> {
            if ("notify_url".equals(received.name()) && received.value().get("enable").getAsInt() == 1) {
                try {
                    assertTrue(releaseRegistration.await(2L * WAIT_MS, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
            return new Answer(200, "dev_st".equals(received.name()) ? FakeController.STATUS : FakeController.OK);
        });

        String registered;
        try {
            initializeOnline();
            registered = controller.requestsNamed("notify_url").get(0).value().get("url").getAsString();

            handler.handleRemoval();
            handler.dispose();
            // The controller could process a request to stop before the registration that is still in progress
            Thread.sleep(500);
            assertEquals(1, controller.requestsNamed("notify_url").size());
        } finally {
            releaseRegistration.countDown();
        }

        awaitAtLeast("notify_url", 2);
        Received last = controller.requestsNamed("notify_url").get(1);
        assertEquals(registered, last.value().get("url").getAsString());
        assertEquals(0, last.value().get("enable").getAsInt());
        verifyStatus(ThingStatus.REMOVED, ThingStatusDetail.NONE);
    }

    @Test
    public void removalDuringAStatusRequestDoesNotRegisterAgain() throws Exception {
        initializeOnline();
        CountDownLatch statusRequested = new CountDownLatch(1);
        CountDownLatch releaseStatus = new CountDownLatch(1);
        controller.answerWith(received -> {
            if ("dev_st".equals(received.name())) {
                statusRequested.countDown();
                try {
                    assertTrue(releaseStatus.await(2L * WAIT_MS, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return new Answer(200, FakeController.STATUS);
            }
            return new Answer(200, FakeController.OK);
        });
        FutureTask<@Nullable Void> poll = new FutureTask<>(handler::poll, null);
        Thread.startVirtualThread(poll);
        try {
            assertTrue(statusRequested.await(WAIT_MS, TimeUnit.MILLISECONDS));
            handler.handleRemoval();
            awaitRequests("notify_url", 2);
        } finally {
            releaseStatus.countDown();
        }
        poll.get(WAIT_MS, TimeUnit.MILLISECONDS);

        List<Received> requests = controller.requestsNamed("notify_url");
        assertEquals(2, requests.size());
        assertEquals(0, requests.get(1).value().get("enable").getAsInt());
    }

    @Test
    public void disposingKeepsTheStatusReports() {
        initializeOnline();
        int requests = controller.requestsNamed("notify_url").size();

        handler.dispose();

        verify(callback, after(500).never()).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.REMOVED));
        assertEquals(requests, controller.requestsNamed("notify_url").size());
    }

    @Test
    public void controllerCommandsAreSentAndTheirStatePublished() {
        initializeOnline();

        handler.handleCommand(channel("controller", "led-brightness"), new PercentType(40));
        handler.handleCommand(channel("controller", "server-monitor"), OnOffType.OFF);
        handler.handleCommand(channel("controller", "command"), new StringType("identify"));

        verify(callback, timeout(WAIT_MS)).stateUpdated(channel("controller", "led-brightness"), new PercentType(40));
        verify(callback, timeout(WAIT_MS)).stateUpdated(channel("controller", "server-monitor"), OnOffType.OFF);
        awaitRequests("identify", 1);
        assertEquals("{\"brightness\":40}", controller.requestsNamed("status_led").get(0).value().toString());
        assertEquals("{\"enable\":false}", controller.requestsNamed("server_monitor").get(0).value().toString());
    }

    @Test
    public void statusReportUpdatesTheDoor() throws Exception {
        initializeOnline();

        sendReport(notificationPort(), FakeController.STATUS.replace("\"status\":\"open\"", "\"status\":\"close\"")
                .replace("\"data\"", "\"notify\":{\"door_idx\":0,\"event\":\"close\"},\"data\""));

        verify(callback, timeout(WAIT_MS)).stateUpdated(channel("door1", "status"), new StringType("close"));
    }

    @Test
    public void statusReportsOfOtherDevicesAndMalformedReportsAreIgnored() throws Exception {
        initializeOnline();
        int port = notificationPort();

        sendReport(port, FakeController.STATUS.replace("_30_ae_a4_80_18_80_", "_30_ae_a4_80_18_81_")
                .replace("\"status\":\"open\"", "\"status\":\"close\""));
        sendReport(port, "{\"result\":");
        // A report that is handled, to know the ones before it were processed
        sendReport(port, FakeController.STATUS.replace("\"led_brightness\":100", "\"led_brightness\":10"));

        verify(callback, timeout(WAIT_MS)).stateUpdated(channel("controller", "led-brightness"), new PercentType(10));
        verify(callback, never()).stateUpdated(channel("door1", "status"), new StringType("close"));
    }

    @Test
    public void statusReportsFromOtherAddressesAreIgnored() throws Exception {
        // A controller address that the loopback interface is not
        handler = newHandler(Map.of("hostname", "192.0.2.1", "token", "123456"));
        initializeOnline();

        sendReport(notificationPort(), FakeController.STATUS.replace("\"status\":\"open\"", "\"status\":\"close\""));

        verify(callback, after(1000).never()).stateUpdated(channel("door1", "status"), new StringType("close"));
    }

    @Test
    public void failedRegistrationForReportsKeepsTheThingOnline() {
        controller.answerWith(received -> switch (received.name()) {
            case "dev_st" -> new Answer(200, FakeController.STATUS);
            case "notify_url" -> new Answer(200, "{\"result\":\"Fail\",\"info\":\"not supported\"}");
            default -> new Answer(200, FakeController.OK);
        });

        initializeOnline();
        awaitRequests("notify_url", 1);

        verify(callback, after(500).never()).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }

    @Test
    public void refreshPublishesTheLastStatusWithoutARequest() {
        initializeOnline();
        int requests = controller.requests.size();

        handler.handleCommand(channel("door1", "status"), RefreshType.REFRESH);

        verify(callback, timeout(WAIT_MS).times(2)).stateUpdated(channel("door1", "status"), new StringType("open"));
        assertEquals(requests, controller.requests.size());
    }

    @Test
    public void failedCommandSetsTheThingOffline() {
        initializeOnline();
        controller.setUnreachable(true);

        handler.handleCommand(channel("door1", "control"), new StringType("open"));

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    public void commandQueuedBeforeDisposeIsNotSent() throws Exception {
        initializeOnline();
        // Occupy every thread of the handlers' pool, so that the command waits in the queue
        ScheduledExecutorService pool = ThreadPoolManager.getScheduledPool("thingHandler");
        int threads = ((ThreadPoolExecutor) pool).getCorePoolSize();
        CountDownLatch busy = new CountDownLatch(threads);
        CountDownLatch release = new CountDownLatch(1);
        for (int i = 0; i < threads; i++) {
            pool.execute(() -> {
                busy.countDown();
                try {
                    release.await(WAIT_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        try {
            assertTrue(busy.await(WAIT_MS, TimeUnit.MILLISECONDS));
            clearInvocations(callback);
            handler.handleCommand(channel("door1", "control"), new StringType("open"));
            handler.dispose();
        } finally {
            release.countDown();
        }
        CountDownLatch drained = new CountDownLatch(1);
        pool.execute(drained::countDown);
        assertTrue(drained.await(WAIT_MS, TimeUnit.MILLISECONDS));

        verify(callback, after(500).never()).stateUpdated(any(), any());
        assertTrue(controller.requestsNamed("door_op").isEmpty());
    }

    @Test
    public void anotherControllerAtTheAddressIsNotUsed() {
        handler = newHandler(Map.of("hostname", "127.0.0.1", "token", "123456"),
                Map.of(Thing.PROPERTY_MAC_ADDRESS, "aabbccddeeff"));

        handler.initialize();

        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals("@text/offline.comm-error.other-controller [\"30aea4801880\"]",
                handler.getThing().getStatusInfo().getDescription());
        assertEquals("aabbccddeeff", handler.getThing().getProperties().get(Thing.PROPERTY_MAC_ADDRESS));
        assertTrue(controller.requestsNamed("notify_url").isEmpty());
        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    public void commandsAreSuspendedWhileAnotherControllerHasTheAddress() {
        initializeOnline();
        clearInvocations(callback);
        controller.answerWith(received -> "dev_st".equals(received.name())
                ? new Answer(200, FakeController.STATUS.replace("_30_ae_a4_80_18_80_", "_30_ae_a4_80_18_81_"))
                : new Answer(200, FakeController.OK));
        handler.poll();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        handler.handleCommand(channel("door1", "control"), new StringType("open"));
        handler.handleCommand(channel("controller", "command"), new StringType("identify"));

        verify(callback, after(500).never()).stateUpdated(any(), any());
        assertTrue(controller.requestsNamed("door_op").isEmpty());
        assertTrue(controller.requestsNamed("identify").isEmpty());

        clearInvocations(callback);
        controller.answerWith(received -> "dev_st".equals(received.name()) ? new Answer(200, FakeController.STATUS)
                : new Answer(200, FakeController.OK));
        handler.poll();
        verifyStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE);

        handler.handleCommand(channel("door1", "control"), new StringType("close"));

        awaitRequests("door_op", 1);
    }

    @Test
    public void statusWithoutAValidDeviceIdIsNotTheExpectedController() {
        handler = newHandler(Map.of("hostname", "127.0.0.1", "token", "123456"),
                Map.of(Thing.PROPERTY_MAC_ADDRESS, "30aea4801880"));
        for (String status : List.of(FakeController.STATUS.replace("\"dev_id\":\"_30_ae_a4_80_18_80_\",", ""),
                FakeController.STATUS.replace("_30_ae_a4_80_18_80_", "not-a-device-id"))) {
            clearInvocations(callback);
            controller.answerWith(received -> "dev_st".equals(received.name()) ? new Answer(200, status)
                    : new Answer(200, FakeController.OK));
            handler.initialize();
            verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
            assertEquals("@text/offline.comm-error.no-device-id", handler.getThing().getStatusInfo().getDescription());

            handler.handleCommand(channel("door1", "control"), new StringType("open"));

            verify(callback, after(500).never()).stateUpdated(any(), any());
            assertTrue(controller.requestsNamed("door_op").isEmpty());
            handler.dispose();
        }
    }

    @Test
    public void thingWithoutAMacAcceptsAStatusWithoutADeviceId() {
        controller.answerWith(received -> "dev_st".equals(received.name())
                ? new Answer(200, FakeController.STATUS.replace("\"dev_id\":\"_30_ae_a4_80_18_80_\",", ""))
                : new Answer(200, FakeController.OK));

        initializeOnline();
        handler.handleCommand(channel("door1", "control"), new StringType("close"));

        awaitRequests("door_op", 1);
    }

    @Test
    public void commandsBeforeTheFirstStatusAreNotSent() {
        controller.setUnreachable(true);
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        controller.setUnreachable(false);

        handler.handleCommand(channel("door1", "control"), new StringType("open"));

        verify(callback, after(500).never()).stateUpdated(any(), any());
        assertTrue(controller.requestsNamed("door_op").isEmpty());
    }

    @Test
    public void statusOfAnEarlierConfigurationDoesNotVerifyTheNewController() {
        Thing thing = spy(handler.getThing());
        handler = new TailwindHandler(thing, controller.httpClient, networkAddressService, udpReceiver);
        handler.setCallback(callback);
        controller.setUnreachable(true);
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        clearInvocations(callback);
        controller.setUnreachable(false);

        // The Thing is edited while the status request compares the MAC address of its answer
        AtomicBoolean edited = new AtomicBoolean();
        doAnswer(invocation -> {
            if (edited.compareAndSet(false, true)) {
                handler.dispose();
                controller.setUnreachable(true);
                handler.initialize();
                verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
                controller.setUnreachable(false);
            }
            return invocation.callRealMethod();
        }).when(thing).getProperties();
        handler.poll();
        assertTrue(edited.get());

        handler.handleCommand(channel("door1", "control"), new StringType("open"));

        verify(callback, after(500).never()).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        assertTrue(controller.requestsNamed("door_op").isEmpty());
    }

    @Test
    public void statusReportsAreIgnoredWhileOffline() throws Exception {
        initializeOnline();
        int port = notificationPort();
        controller.setUnreachable(true);
        handler.poll();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        sendReport(port, FakeController.STATUS.replace("\"status\":\"open\"", "\"status\":\"close\""));

        verify(callback, after(1000).never()).stateUpdated(channel("door1", "status"), new StringType("close"));
    }

    @Test
    public void removalAfterReconfigurationDoesNotStopReportsOfTheOldRegistration() {
        initializeOnline();
        handler.dispose();
        controller.answerWith(received -> new Answer(500, "{}"));
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        handler.handleRemoval();

        verify(callback, timeout(WAIT_MS)).statusUpdated(any(),
                argThat(info -> info.getStatus() == ThingStatus.REMOVED));
        verify(callback, after(500).atLeastOnce()).statusUpdated(any(), any());
        assertEquals(1, controller.requestsNamed("notify_url").size());
    }

    @Test
    public void lateRegistrationDoesNotOverwriteNewNotificationAddress() throws Exception {
        controller.answerAllWith(500, "{}");
        handler.initialize();
        verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

        CountDownLatch oldRequestReceived = new CountDownLatch(1);
        CountDownLatch releaseOldResponse = new CountDownLatch(1);
        controller.answerWith(received -> {
            if ("notify_url".equals(received.name())) {
                oldRequestReceived.countDown();
                try {
                    assertTrue(releaseOldResponse.await(2L * WAIT_MS, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
            return new Answer(200, "dev_st".equals(received.name()) ? FakeController.STATUS : FakeController.OK);
        });
        FutureTask<@Nullable Void> oldPoll = new FutureTask<>(handler::poll, null);
        Thread.startVirtualThread(oldPoll);
        try {
            assertTrue(oldRequestReceived.await(WAIT_MS, TimeUnit.MILLISECONDS));
            handler.dispose();
            clearInvocations(callback);
            controller.answerAllWith(500, "{}");
            handler.initialize();
            verifyStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);

            when(networkAddressService.getPrimaryIpv4HostAddress()).thenReturn("127.0.0.2");
            controller.answerWith(received -> new Answer(200,
                    "dev_st".equals(received.name()) ? FakeController.STATUS : FakeController.OK));
            handler.poll();
        } finally {
            releaseOldResponse.countDown();
        }
        oldPoll.get(WAIT_MS, TimeUnit.MILLISECONDS);
        awaitRequests("notify_url", 2);
        String currentAddress = controller.requestsNamed("notify_url").get(1).value().get("url").getAsString();

        handler.handleRemoval();

        awaitRequests("notify_url", 3);
        Received disable = controller.requestsNamed("notify_url").get(2);
        assertEquals(0, disable.value().get("enable").getAsInt());
        assertEquals(currentAddress, disable.value().get("url").getAsString());
    }

    @Test
    public void disposedHandlerPublishesNothing() throws Exception {
        initializeOnline();
        int port = notificationPort();
        handler.dispose();
        clearInvocations(callback);

        controller.answerWith(received -> new Answer(200, FakeController.OK));
        handler.handleCommand(channel("controller", "led-brightness"), new PercentType(40));
        try {
            sendReport(port, FakeController.STATUS);
        } catch (IOException e) {
            // The port is closed
        }

        verify(callback, after(500).never()).stateUpdated(any(), any());
        assertFalse(controller.requests.stream().anyMatch(r -> "status_led".equals(r.name())));
    }
}
