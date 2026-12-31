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
package org.openhab.binding.homekit.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.openhab.binding.homekit.internal.HomekitBindingConstants.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.homekit.internal.discovery.HomekitEndpoint;
import org.openhab.binding.homekit.internal.discovery.HomekitMdnsDiscoveryParticipant;
import org.openhab.binding.homekit.internal.dto.Characteristic;
import org.openhab.binding.homekit.internal.persistence.HomekitKeyStore;
import org.openhab.binding.homekit.internal.persistence.HomekitTypeProvider;
import org.openhab.binding.homekit.internal.transport.IpTransport;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.mac.MacResolver;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.Command;
import org.osgi.framework.Bundle;

/**
 * Tests that a stand-alone accessory connects to the endpoint announced via mDNS for its unique id, so that Things
 * defined in files keep working when the accessory changes its address or port.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
class TestAccessoryEndpointSelection {

    private static final String UNIQUE_ID = "C1:4D:5B:11:B0:5A";

    private @NonNullByDefault({}) HomekitMdnsDiscoveryParticipant participant;
    private @NonNullByDefault({}) HomekitKeyStore keyStore;
    private @NonNullByDefault({}) MacResolver macResolver;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) ScheduledExecutorService scheduler;
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private final List<ScheduledFuture<?>> futures = new ArrayList<>();
    private @Nullable TestHandler handler;
    private @Nullable ServerSocket server;

    static class TestHandler extends HomekitBaseAccessoryHandler {
        Runnable onAccessoriesLoaded = () -> {
        };

        TestHandler(Thing thing, HomekitKeyStore keyStore, HomekitMdnsDiscoveryParticipant participant,
                MacResolver macResolver) {
            super(thing, mock(HomekitTypeProvider.class), keyStore, mock(TranslationProvider.class), mock(Bundle.class),
                    participant, macResolver);
        }

        @Override
        protected void onConnectedThingAccessoriesLoaded() {
            onAccessoriesLoaded.run();
        }

        @Override
        protected Map<String, Characteristic> getEventedCharacteristics() {
            return Map.of();
        }

        @Override
        protected Map<String, Characteristic> getPolledCharacteristics() {
            return Map.of();
        }

        @Override
        public void onEvent(String json) {
        }

        @Override
        protected void initializeNotReadyThings() {
        }

        @Override
        public void handleCommand(ChannelUID channelUID, Command command) {
        }
    }

    @BeforeEach
    void setup() {
        participant = mock(HomekitMdnsDiscoveryParticipant.class);
        keyStore = mock(HomekitKeyStore.class);
        when(keyStore.getControllerUUID()).thenReturn("controller".getBytes(StandardCharsets.UTF_8));
        Ed25519PrivateKeyParameters controllerKey = new Ed25519PrivateKeyParameters(new SecureRandom());
        when(keyStore.getControllerKey()).thenReturn(controllerKey);
        when(keyStore.getAccessoryKey(UNIQUE_ID))
                .thenReturn(new Ed25519PrivateKeyParameters(new SecureRandom()).generatePublicKey());
        macResolver = mock(MacResolver.class);
        when(macResolver.resolveMac(any())).thenReturn(new CompletableFuture<>());
        callback = mock(ThingHandlerCallback.class);
        scheduler = mock(ScheduledExecutorService.class);
        doAnswer(invocation -> {
            scheduled.add(invocation.getArgument(0));
            delays.add(invocation.getArgument(1));
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            futures.add(future);
            return future;
        }).when(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    @AfterEach
    void tearDown() throws IOException {
        TestHandler handler = this.handler;
        if (handler != null) {
            handler.dispose();
        }
        ServerSocket server = this.server;
        if (server != null) {
            server.close();
        }
    }

    private TestHandler createHandler(Configuration configuration) throws Exception {
        Thing thing = ThingBuilder.create(THING_TYPE_ACCESSORY, new ThingUID(THING_TYPE_ACCESSORY, "test"))
                .withConfiguration(configuration).build();
        return createHandler(thing);
    }

    private TestHandler createHandler(Thing thing) throws Exception {
        TestHandler handler = new TestHandler(thing, keyStore, participant, macResolver);
        Field schedulerField = org.openhab.core.thing.binding.BaseThingHandler.class.getDeclaredField("scheduler");
        schedulerField.setAccessible(true);
        schedulerField.set(handler, scheduler);
        handler.setCallback(callback);
        this.handler = handler;
        return handler;
    }

    private static Configuration config(@Nullable String ipAddress) {
        Configuration configuration = new Configuration();
        configuration.put(CONFIG_UNIQUE_ID, UNIQUE_ID);
        configuration.put(CONFIG_HTTP_HOST_HEADER, "");
        if (ipAddress != null) {
            configuration.put(CONFIG_IP_ADDRESS, ipAddress);
        }
        return configuration;
    }

    private void runScheduled() {
        List<Runnable> tasks = new ArrayList<>(scheduled);
        scheduled.clear();
        tasks.forEach(Runnable::run);
    }

    private ThingStatusInfo lastStatus() {
        ArgumentCaptor<ThingStatusInfo> captor = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(any(Thing.class), captor.capture());
        return captor.getValue();
    }

    /**
     * Starts a fake accessory that records the connection and answers every request with an error, so that the
     * pairing verification fails quickly.
     */
    private CompletableFuture<Boolean> startFakeAccessory(ServerSocket server) {
        CompletableFuture<Boolean> connected = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                connected.complete(true);
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                in.read(new byte[1024]);
                out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException e) {
                connected.complete(false);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return connected;
    }

    @Test
    void connectsToConfiguredAddressEvenIfAnnouncedElsewhere() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        CompletableFuture<Boolean> connected = startFakeAccessory(server);
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(new HomekitEndpoint("127.0.0.1:1", "fake.local:1"));

        TestHandler handler = createHandler(config("127.0.0.1:" + server.getLocalPort()));
        handler.initialize();

        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);

        assertTrue(connected.get(1, TimeUnit.SECONDS), "handler must connect to the configured address");
        verify(participant, never()).getEndpoint(any());
        verify(participant, never()).lookupEndpoint(any(), any());
    }

    @Test
    void connectsToAnnouncedEndpointAfterTheConfiguredAddressFailed() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        CompletableFuture<Boolean> connected = startFakeAccessory(server);
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:" + server.getLocalPort(), "fake.local");
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(announced);
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenReturn(announced);

        // the configured port is stale; nothing listens there
        TestHandler handler = createHandler(config("127.0.0.1:1"));
        handler.initialize();

        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);
        assertFalse(connected.isDone(), "the configured address is tried first");
        verify(participant, never()).lookupEndpoint(any(), any());

        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);

        assertTrue(connected.get(1, TimeUnit.SECONDS), "handler must connect to the announced endpoint");
        verify(participant).lookupEndpoint(UNIQUE_ID, new HomekitEndpoint("127.0.0.1:1", ""));
    }

    @Test
    void waitsForAnnouncementWhenNoAddressIsConfigured() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();

        runScheduled();

        verify(participant).lookupEndpoint(UNIQUE_ID, null);
        ThingStatusInfo status = lastStatus();
        assertEquals(ThingStatus.OFFLINE, status.getStatus());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, status.getStatusDetail());
        assertEquals("@text/error.accessory-not-found", status.getDescription());
        assertEquals(1, scheduled.size(), "a retry must be scheduled");
    }

    @Test
    void invalidConfiguredAddressIsAConfigurationError() throws Exception {
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(new HomekitEndpoint("127.0.0.1:2", "fake.local:2"));
        TestHandler handler = createHandler(config("not-an-address"));
        handler.initialize();

        runScheduled();

        ThingStatusInfo status = lastStatus();
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, status.getStatusDetail());
        assertEquals("@text/error.invalid-ip-address", status.getDescription());
        assertTrue(scheduled.isEmpty(), "not retried");
    }

    @Test
    void announcementOfNewEndpointTriggersReconnect() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        runScheduled(); // accessory not found yet; a retry with a longer delay is scheduled
        scheduled.clear();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<HomekitEndpoint>> listener = ArgumentCaptor.forClass(Consumer.class);
        verify(participant).addEndpointListener(eq(UNIQUE_ID), listener.capture());

        listener.getValue().accept(new HomekitEndpoint("127.0.0.1:2", "fake.local:2"));

        assertEquals(1, scheduled.size(), "a reconnect must be scheduled");

        handler.dispose();
        this.handler = null;
        verify(participant).removeEndpointListener(UNIQUE_ID, listener.getValue());
        scheduled.clear();
        listener.getValue().accept(new HomekitEndpoint("127.0.0.1:3", "fake.local:3"));
        assertTrue(scheduled.isEmpty(), "no reconnect after dispose");
    }

    @Test
    void reconnectStopsPollingUntilOnlineAgain() throws Exception {
        TestHandler handler = createHandler(config(null));
        ScheduledFuture<?> polling = mock(ScheduledFuture.class);
        Field refreshTask = HomekitBaseAccessoryHandler.class.getDeclaredField("refreshTask");
        refreshTask.setAccessible(true);
        refreshTask.set(handler, polling);

        handler.initialize();
        runScheduled();

        verify(polling).cancel(true);
        assertNull(refreshTask.get(handler));
    }

    private Consumer<HomekitEndpoint> endpointListener() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<HomekitEndpoint>> listener = ArgumentCaptor.forClass(Consumer.class);
        verify(participant).addEndpointListener(eq(UNIQUE_ID), listener.capture());
        return listener.getValue();
    }

    @Test
    void pairingIsNotInterruptedByTheAnnouncementOfItsOwnLookup() throws Exception {
        when(keyStore.getAccessoryKey(UNIQUE_ID)).thenReturn(null);
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        startFakeAccessory(server);
        HomekitEndpoint endpoint = new HomekitEndpoint("127.0.0.1:" + server.getLocalPort(), "fake.local");

        TestHandler handler = createHandler(config(null));
        handler.initialize();
        scheduled.clear();
        Consumer<HomekitEndpoint> listener = endpointListener();
        List<Integer> scheduledDuringLookup = new ArrayList<>();
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            doReturn(endpoint).when(participant).getEndpoint(UNIQUE_ID);
            listener.accept(endpoint); // the lookup caches the endpoint, which notifies the listeners
            scheduledDuringLookup.add(scheduled.size());
            return endpoint;
        });

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> handler.pair("123-45-678", false));

        assertEquals(List.of(0), scheduledDuringLookup, "no reconnect while pairing");
        assertTrue(scheduled.isEmpty(), "the endpoint used for pairing is no reason to reconnect afterwards");
    }

    @Test
    void endpointAnnouncedDuringAConnectionAttemptIsHandledAfterwards() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        Consumer<HomekitEndpoint> listener = endpointListener();
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            // announced just after the lookup missed the accessory
            doReturn(announced).when(participant).getEndpoint(UNIQUE_ID);
            listener.accept(announced);
            assertTrue(scheduled.isEmpty(), "no reconnect while the attempt runs");
            return null;
        });

        runScheduled();

        // the back-off retry is replaced by a prompt one
        assertEquals(List.of(4L, 2L), delays.subList(1, delays.size()));
        verify(futures.get(1)).cancel(false);
    }

    @Test
    void endpointThatTheAttemptFailedOnIsNotRetriedPromptly() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        Consumer<HomekitEndpoint> listener = endpointListener();
        // nothing listens on port 1, so the attempt fails on the endpoint its own lookup announced
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:1", "fake.local:1");
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            doReturn(announced).when(participant).getEndpoint(UNIQUE_ID);
            listener.accept(announced);
            return announced;
        });

        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);

        // only the back-off retry, which looks the accessory up again
        assertEquals(List.of(4L), delays.subList(1, delays.size()));
    }

    @Test
    void disposeDuringEndpointLookupStopsTheAttempt() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            handler.dispose();
            return new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        });

        runScheduled();
        this.handler = null;

        verify(macResolver, never()).resolveMac(any());
        Field ipTransport = HomekitBaseAccessoryHandler.class.getDeclaredField("ipTransport");
        ipTransport.setAccessible(true);
        assertNull(ipTransport.get(handler), "no connection after dispose");
        assertTrue(scheduled.isEmpty(), "no retry after dispose");
    }

    @Test
    void endpointAnnouncedDuringSessionUpgradeIsHandledAfterwards() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        runScheduled(); // accessory not found yet
        scheduled.clear();
        delays.clear();
        Consumer<HomekitEndpoint> listener = endpointListener();
        Field upgrade = HomekitBaseAccessoryHandler.class.getDeclaredField("sessionUpgradeInProgress");
        upgrade.setAccessible(true);
        ((AtomicBoolean) upgrade.get(handler)).set(true);
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(announced);

        listener.accept(announced);
        assertTrue(scheduled.isEmpty(), "a reconnect would be skipped during the upgrade");

        Method fetch = HomekitBaseAccessoryHandler.class.getDeclaredMethod("fetchAccessoriesAfterUpgrade", int.class,
                IpTransport.class);
        fetch.setAccessible(true);
        fetch.invoke(handler, 0, mock(IpTransport.class));

        assertEquals(List.of(2L), delays, "reconnect once the upgrade has finished");
    }

    @Test
    void announcementIsIgnoredWhileTheConfiguredAddressIsInUse() throws Exception {
        HomekitEndpoint configured = new HomekitEndpoint("127.0.0.1:2", "");
        TestHandler handler = createHandler(config(configured.ipAddress()));
        handler.initialize();
        scheduled.clear();
        delays.clear();
        Field transportEndpoint = HomekitBaseAccessoryHandler.class.getDeclaredField("transportEndpoint");
        transportEndpoint.setAccessible(true);
        transportEndpoint.set(handler, configured);
        Consumer<HomekitEndpoint> listener = endpointListener();

        listener.accept(new HomekitEndpoint("127.0.0.1:3", "fake.local:3"));
        assertTrue(scheduled.isEmpty(), "the configured address takes precedence");

        endpointFailed(handler, configured);
        listener.accept(new HomekitEndpoint("127.0.0.1:4", "fake.local:4"));
        assertEquals(List.of(2L), delays, "reconnect to the announced address once the configured one failed");
    }

    @Test
    void everyAnnouncedEndpointIsTriedBeforeTheConfiguredOneAgain() throws Exception {
        HomekitEndpoint configured = new HomekitEndpoint("127.0.0.1:1", "");
        HomekitEndpoint first = new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        HomekitEndpoint second = new HomekitEndpoint("127.0.0.1:3", "fake.local:3");
        List<HomekitEndpoint> candidates = List.of(first, second);
        Set<HomekitEndpoint> failed = new HashSet<>();
        // offers the announced endpoints in turn, as the participant does
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            HomekitEndpoint lastFailed = invocation.getArgument(1);
            if (lastFailed != null && candidates.contains(lastFailed)) {
                failed.add(lastFailed);
            }
            if (failed.containsAll(candidates)) {
                failed.clear();
                failed.add(Objects.requireNonNull(lastFailed));
            }
            return candidates.stream().filter(e -> !failed.contains(e)).findFirst().orElseThrow();
        });
        TestHandler handler = createHandler(config(configured.ipAddress()));
        handler.initialize();

        List<HomekitEndpoint> tried = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            HomekitEndpoint endpoint = Objects.requireNonNull(checkedEndpoint(handler));
            tried.add(endpoint);
            endpointFailed(handler, endpoint);
        }

        assertEquals(List.of(configured, first, second, configured, first, second), tried);
    }

    @Test
    void theConfiguredEndpointIsTriedFirstAgainAfterASuccess() throws Exception {
        HomekitEndpoint configured = new HomekitEndpoint("127.0.0.1:1", "");
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenReturn(announced);
        TestHandler handler = createHandler(config(configured.ipAddress()));
        handler.initialize();

        endpointFailed(handler, configured);
        assertEquals(announced, checkedEndpoint(handler));
        Method succeeded = HomekitBaseAccessoryHandler.class.getDeclaredMethod("endpointSucceeded");
        succeeded.setAccessible(true);
        succeeded.invoke(handler);

        assertEquals(configured, checkedEndpoint(handler));
    }

    @Test
    void aNewlyConfiguredAddressIsTriedFirst() throws Exception {
        HomekitEndpoint configured = new HomekitEndpoint("127.0.0.1:1", "");
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any()))
                .thenReturn(new HomekitEndpoint("127.0.0.1:2", "fake.local:2"));
        TestHandler handler = createHandler(config(configured.ipAddress()));
        handler.initialize();
        endpointFailed(handler, configured);

        handler.thingUpdated(ThingBuilder.create(THING_TYPE_ACCESSORY, new ThingUID(THING_TYPE_ACCESSORY, "test"))
                .withConfiguration(config("127.0.0.1:4")).build());

        assertEquals(new HomekitEndpoint("127.0.0.1:4", ""), checkedEndpoint(handler));
    }

    @Test
    void failureOnAReplacedSessionIsIgnored() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        scheduled.clear();
        int generation = handler.sessionGeneration();
        Method attempt = HomekitBaseAccessoryHandler.class.getDeclaredMethod("attemptConnect");
        attempt.setAccessible(true);
        attempt.invoke(handler); // a reconnect replaces the session
        scheduled.clear();
        clearInvocations(callback);

        handler.onCommunicationError(new IOException("closed"), "polling error", generation);

        verify(callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
        assertTrue(scheduled.isEmpty(), "the reconnect that replaced the session is under way");

        handler.onCommunicationError(new IOException("timeout"), "polling error", handler.sessionGeneration());

        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, lastStatus().getStatusDetail());
    }

    @Test
    void failedVerificationAfterDisposeReportsNothing() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        TestHandler handler = createHandler(config("127.0.0.1:" + server.getLocalPort()));
        handler.initialize();
        Thread accessory = new Thread(() -> {
            try (Socket socket = server.accept()) {
                socket.getInputStream().read(new byte[1024]);
                handler.dispose(); // the Thing is disabled while Pair-Verify runs
            } catch (IOException e) {
                // the test fails on the missing status below
            }
        });
        accessory.setDaemon(true);
        accessory.start();
        clearInvocations(callback);

        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);
        accessory.join(5000);

        verify(callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
        Field failedEndpoint = HomekitBaseAccessoryHandler.class.getDeclaredField("failedEndpoint");
        failedEndpoint.setAccessible(true);
        assertNull(failedEndpoint.get(handler), "a disposed attempt must not record a failure");
    }

    @Test
    void configuredAddressIsTriedFirstAgainAfterReinitialization() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        CompletableFuture<Boolean> connected = startFakeAccessory(server);
        HomekitEndpoint configured = new HomekitEndpoint("127.0.0.1:" + server.getLocalPort(), "");
        TestHandler handler = createHandler(config(configured.ipAddress()));
        handler.initialize();
        endpointFailed(handler, configured);
        scheduled.clear();

        handler.dispose();
        handler.initialize();
        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);

        assertTrue(connected.get(1, TimeUnit.SECONDS), "the configured address is tried first");
        verify(participant, never()).lookupEndpoint(any(), any());
    }

    @Test
    void upgradeOfADisposedSessionLeavesTheNewUpgradeAlone() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        IpTransport upgraded = mock(IpTransport.class);
        startSessionUpgrade(handler, upgraded);
        Field lifecycle = HomekitBaseAccessoryHandler.class.getDeclaredField("lifecycle");
        lifecycle.setAccessible(true);
        int upgradeLifecycle = (int) lifecycle.get(handler);
        IpTransport next = mock(IpTransport.class);
        when(upgraded.get(any(), any())).thenAnswer(invocation -> {
            handler.dispose();
            handler.initialize();
            startSessionUpgrade(handler, next); // the next lifecycle upgrades its own session
            throw new IOException("closed");
        });
        Method fetch = HomekitBaseAccessoryHandler.class.getDeclaredMethod("fetchAccessoriesAfterUpgrade", int.class,
                IpTransport.class);
        fetch.setAccessible(true);

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> fetch.invoke(handler, upgradeLifecycle, upgraded));

        Field upgrade = HomekitBaseAccessoryHandler.class.getDeclaredField("sessionUpgradeInProgress");
        upgrade.setAccessible(true);
        assertTrue(((AtomicBoolean) upgrade.get(handler)).get(), "the new session upgrade is still running");
    }

    private static @Nullable HomekitEndpoint checkedEndpoint(TestHandler handler) throws Exception {
        Method checked = HomekitBaseAccessoryHandler.class.getDeclaredMethod("checkedEndpoint", String.class,
                boolean.class);
        checked.setAccessible(true);
        return (HomekitEndpoint) checked.invoke(handler, UNIQUE_ID, true);
    }

    private static void endpointFailed(TestHandler handler, @Nullable HomekitEndpoint endpoint) throws Exception {
        Method failed = HomekitBaseAccessoryHandler.class.getDeclaredMethod("endpointFailed", HomekitEndpoint.class);
        failed.setAccessible(true);
        failed.invoke(handler, endpoint);
    }

    @Test
    void pairingLooksUpTheAccessoryEvenIfItIsKnown() throws Exception {
        when(keyStore.getAccessoryKey(UNIQUE_ID)).thenReturn(null);
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(new HomekitEndpoint("127.0.0.1:2", "fake.local:2"));
        TestHandler handler = createHandler(config(null));
        handler.initialize();

        handler.pair("123-45-678", false);

        verify(participant).lookupEndpoint(UNIQUE_ID, null);
    }

    @Test
    void disposeDuringAFailedLookupReportsNoStatus() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            handler.dispose();
            return null;
        });
        clearInvocations(callback);

        runScheduled();
        this.handler = null;

        verify(callback, never()).statusUpdated(any(Thing.class), any(ThingStatusInfo.class));
        assertTrue(scheduled.isEmpty(), "no retry after dispose");
    }

    @Test
    void announcementOfANewHostNameAtTheSameAddressKeepsTheConnection() throws Exception {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        startFakeAccessory(server);
        String address = "127.0.0.1:" + server.getLocalPort();
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(new HomekitEndpoint(address, "old.local"));
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        assertTimeoutPreemptively(Duration.ofSeconds(30), this::runScheduled);
        scheduled.clear();
        delays.clear();

        endpointListener().accept(new HomekitEndpoint(address, "new.local"));
        assertTrue(scheduled.isEmpty(), "a new host name alone does not break the connection");

        endpointListener().accept(new HomekitEndpoint("127.0.0.1:1", "new.local"));
        assertEquals(List.of(2L), delays, "a new address or port does");
    }

    @Test
    void connectionAttemptDoesNotHoldTheHandlerMonitorDuringTheLookup() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        CountDownLatch inLookup = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenAnswer(invocation -> {
            inLookup.countDown();
            release.await(30, TimeUnit.SECONDS);
            return null;
        });
        List<Runnable> tasks = new ArrayList<>(scheduled);
        scheduled.clear();
        Thread attempt = new Thread(() -> tasks.forEach(Runnable::run));
        attempt.setDaemon(true);
        attempt.start();
        try {
            assertTrue(inLookup.await(30, TimeUnit.SECONDS));
            // dispose() of a subclass may synchronize on the handler; it must not wait for the network
            CompletableFuture<Boolean> monitorFree = CompletableFuture.supplyAsync(() -> {
                synchronized (handler) {
                    return true;
                }
            });
            assertTrue(monitorFree.get(10, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            attempt.join(30_000);
        }
    }

    @Test
    void pairingFallsBackToTheAnnouncedEndpointWhenTheConfiguredAddressRefuses() throws Exception {
        when(keyStore.getAccessoryKey(UNIQUE_ID)).thenReturn(null);
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        this.server = server;
        CompletableFuture<Boolean> connected = startFakeAccessory(server);
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:" + server.getLocalPort(), "fake.local");
        when(participant.lookupEndpoint(eq(UNIQUE_ID), any())).thenReturn(announced);

        // the configured port is stale; nothing listens there
        TestHandler handler = createHandler(config("127.0.0.1:1"));
        handler.initialize();
        scheduled.clear();

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> handler.pair("123-45-678", false));

        assertTrue(connected.get(1, TimeUnit.SECONDS), "pairing must use the endpoint announced via mDNS");
        verify(participant).lookupEndpoint(UNIQUE_ID, new HomekitEndpoint("127.0.0.1:1", ""));
    }

    @Test
    void connectedAddressIsThatOfTheCurrentConnection() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        assertNull(handler.connectedIpAddress());

        Field transportEndpoint = HomekitBaseAccessoryHandler.class.getDeclaredField("transportEndpoint");
        transportEndpoint.setAccessible(true);
        transportEndpoint.set(handler, new HomekitEndpoint("10.0.0.20:51827", "fake.local"));

        assertEquals("10.0.0.20:51827", handler.connectedIpAddress());
    }

    @Test
    void bridgedAccessoryUsesTheAddressOfTheBridgeConnection() throws Exception {
        Thing bridgeThing = ThingBuilder.create(THING_TYPE_BRIDGE, new ThingUID(THING_TYPE_BRIDGE, "bridge"))
                .withConfiguration(config(null)).build();
        HomekitBridgeHandler bridgeHandler = mock(HomekitBridgeHandler.class);
        when(bridgeHandler.connectedIpAddress()).thenReturn("10.0.0.21:51827");
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(bridgeHandler);
        when(callback.getBridge(bridgeThing.getUID())).thenReturn(bridge);

        Configuration configuration = new Configuration();
        configuration.put(CONFIG_ACCESSORY_ID, BigDecimal.valueOf(2));
        Thing thing = ThingBuilder
                .create(THING_TYPE_BRIDGED_ACCESSORY, new ThingUID(THING_TYPE_BRIDGED_ACCESSORY, "camera"))
                .withBridge(bridgeThing.getUID()).withConfiguration(configuration).build();
        TestHandler handler = createHandler(thing);
        handler.initialize();

        assertEquals("10.0.0.21:51827", handler.connectedIpAddress());
    }

    private void startSessionUpgrade(TestHandler handler, IpTransport transport) throws Exception {
        Field ipTransport = HomekitBaseAccessoryHandler.class.getDeclaredField("ipTransport");
        ipTransport.setAccessible(true);
        ipTransport.set(handler, transport);
        Field upgrade = HomekitBaseAccessoryHandler.class.getDeclaredField("sessionUpgradeInProgress");
        upgrade.setAccessible(true);
        ((AtomicBoolean) upgrade.get(handler)).set(true);
    }

    private void finishSessionUpgrade(TestHandler handler, IpTransport upgradedTransport) throws Exception {
        Field lifecycle = HomekitBaseAccessoryHandler.class.getDeclaredField("lifecycle");
        lifecycle.setAccessible(true);
        Method fetch = HomekitBaseAccessoryHandler.class.getDeclaredMethod("fetchAccessoriesAfterUpgrade", int.class,
                IpTransport.class);
        fetch.setAccessible(true);
        assertTimeoutPreemptively(Duration.ofSeconds(30),
                () -> fetch.invoke(handler, lifecycle.get(handler), upgradedTransport));
    }

    private static IpTransport transportWithoutAccessories() throws Exception {
        IpTransport transport = mock(IpTransport.class);
        when(transport.get(any(), any())).thenReturn("{\"accessories\":[]}".getBytes(StandardCharsets.UTF_8));
        return transport;
    }

    @Test
    void readinessWorkFinishesBeforeADeferredReconnect() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        runScheduled(); // accessory not found yet
        scheduled.clear();
        delays.clear();
        IpTransport transport = transportWithoutAccessories();
        startSessionUpgrade(handler, transport);
        HomekitEndpoint announced = new HomekitEndpoint("127.0.0.1:2", "fake.local:2");
        when(participant.getEndpoint(UNIQUE_ID)).thenReturn(announced);
        endpointListener().accept(announced);
        List<Integer> scheduledWhenReady = new ArrayList<>();
        handler.onAccessoriesLoaded = () -> scheduledWhenReady.add(scheduled.size());

        finishSessionUpgrade(handler, transport);

        assertEquals(List.of(0), scheduledWhenReady, "the readiness work runs once, before the reconnect");
        assertEquals(List.of(2L), delays, "the deferred reconnect follows the readiness work");
    }

    @Test
    void readinessWorkIsSkippedWhenTheSessionWasReplaced() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        IpTransport upgraded = transportWithoutAccessories();
        startSessionUpgrade(handler, upgraded);
        AtomicBoolean ready = new AtomicBoolean();
        handler.onAccessoriesLoaded = () -> ready.set(true);
        IpTransport replacement = mock(IpTransport.class);
        when(upgraded.get(any(), any())).thenAnswer(invocation -> {
            startSessionUpgrade(handler, replacement); // replaced while fetching
            return "{\"accessories\":[]}".getBytes(StandardCharsets.UTF_8);
        });

        finishSessionUpgrade(handler, upgraded);

        assertFalse(ready.get(), "a replaced session must not mark the Thing ready");
    }

    @Test
    void reconnectDueDuringTheSessionUpgradeRunsAfterwards() throws Exception {
        TestHandler handler = createHandler(config(null));
        handler.initialize();
        IpTransport transport = transportWithoutAccessories();
        startSessionUpgrade(handler, transport);
        runScheduled(); // the attempt is due during the upgrade, so it is skipped
        when(futures.getFirst().isDone()).thenReturn(true);
        verify(participant, never()).lookupEndpoint(any(), any());

        finishSessionUpgrade(handler, transport);

        assertEquals(1, scheduled.size(), "the skipped reconnect must be scheduled again");
    }
}
