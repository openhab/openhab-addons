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
package org.openhab.binding.ocpp.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ocpp.internal.config.OcppServerConfiguration;
import org.openhab.binding.ocpp.internal.transport.OcppTransport;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import eu.chargetime.ocpp.model.Confirmation;
import eu.chargetime.ocpp.model.Request;
import eu.chargetime.ocpp.model.core.BootNotificationRequest;
import eu.chargetime.ocpp.model.core.ChangeConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.ChangeConfigurationRequest;
import eu.chargetime.ocpp.model.core.ConfigurationStatus;
import eu.chargetime.ocpp.model.core.GetConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.GetConfigurationRequest;
import eu.chargetime.ocpp.model.core.KeyValueType;

/**
 * Tests the configuration a charge point receives after it boots and the outbound-request
 * serialization around it.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null" })
class OcppBootConfigTest {

    private static final ThingUID SERVER_UID = new ThingUID(THING_TYPE_SERVER, "server");
    private static final ThingUID CP_UID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");

    private @NonNullByDefault({}) OcppChargePointHandler handler;
    private @NonNullByDefault({}) OcppTransport transport;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) OcppServerConfiguration serverConfig;
    private @NonNullByDefault({}) OcppServerBridgeHandler serverHandler;
    private @NonNullByDefault({}) UUID session;
    private final List<ChangeConfigurationRequest> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        serverConfig = new OcppServerConfiguration();
        serverConfig.meterValuesData = "";
        serverConfig.disableRemoteTxAuthorization = true;

        transport = mock(OcppTransport.class);
        acceptEverything();

        serverHandler = mock(OcppServerBridgeHandler.class);
        when(serverHandler.getServerConfig()).thenReturn(serverConfig);
        when(serverHandler.getTransport()).thenReturn(transport);
        when(serverHandler.localAuthListVersion(any(), any())).thenReturn(1);

        Bridge serverThing = mock(Bridge.class);
        when(serverThing.getHandler()).thenReturn(serverHandler);

        Bridge cpThing = mock(Bridge.class);
        when(cpThing.getUID()).thenReturn(CP_UID);
        when(cpThing.getBridgeUID()).thenReturn(SERVER_UID);
        when(cpThing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(cpThing.getConfiguration())
                .thenReturn(new Configuration(Map.of("chargePointId", "charger", "configSettleSeconds", 0)));

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(SERVER_UID)).thenReturn(serverThing);

        handler = new OcppChargePointHandler(cpThing);
        handler.setCallback(callback);
        handler.initialize();
        session = UUID.randomUUID();
        handler.onConnected(session);
    }

    private void acceptEverything() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
    }

    private void record(Request request) {
        if (request instanceof ChangeConfigurationRequest change) {
            synchronized (sent) {
                sent.add(change);
            }
        }
    }

    private List<String> sentValuesFor(String key) {
        synchronized (sent) {
            return sent.stream().filter(r -> key.equals(r.getKey())).map(ChangeConfigurationRequest::getValue).toList();
        }
    }

    private static void awaitSize(List<?> list, int size) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (list.size() < size && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(size, list.size());
    }

    private void awaitReady() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (!handler.isReady() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(handler.isReady(), "charge point should have become ready");
    }

    @Test
    void outboundRequestsAreSerializedToOneCallInFlight() throws InterruptedException {
        // OCPP-J keeps one CALL outstanding: the second send waits until the first settles.
        handler.onHeartbeat();
        awaitReady();

        ChangeConfigurationRequest first = new ChangeConfigurationRequest("First", "1");
        ChangeConfigurationRequest second = new ChangeConfigurationRequest("Second", "2");
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> firstResult = new CompletableFuture<>();
        when(transport.send(any(), eq(first))).thenReturn(firstResult);

        handler.send(first);
        handler.send(second);

        verify(transport, timeout(1000)).send(any(), eq(first));
        verify(transport, org.mockito.Mockito.after(500).never()).send(any(), eq(second));

        firstResult.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        verify(transport, timeout(1000)).send(any(), eq(second));
    }

    @Test
    void theStatusProbePathIsSerializedToo() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> firstProbe = new CompletableFuture<>();
        when(transport.send(any(), any())).thenReturn(firstProbe);

        handler.sendNow(
                new eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest(
                        eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType.StatusNotification),
                unbooted());
        handler.sendNow(
                new eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest(
                        eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType.StatusNotification),
                unbooted());

        verify(transport, timeout(1000).times(1)).send(any(), any());
        verify(transport, org.mockito.Mockito.after(400).times(1)).send(any(), any());
        firstProbe.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        verify(transport, timeout(1000).times(2)).send(any(), any());
    }

    @Test
    void aReconnectDoesNotWedgeTheDispatcherBehindAnInFlightRequestFromTheOldSession() throws InterruptedException {
        // The library never completes the old promise on session close, so the dispatcher must abandon it on
        // reconnect.
        handler.onHeartbeat();
        awaitReady();

        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> firstNeverAnswers = new CompletableFuture<>();
        ChangeConfigurationRequest first = new ChangeConfigurationRequest("First", "1");
        when(transport.send(any(), eq(first))).thenReturn(firstNeverAnswers);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> firstResult = handler.send(first)
                .toCompletableFuture();
        verify(transport, timeout(1000)).send(any(), eq(first));

        handler.onConnected(UUID.randomUUID());
        assertTrue(firstResult.isCompletedExceptionally(),
                "the in-flight request must be abandoned on the session change");

        handler.onHeartbeat();
        awaitReady();
        ChangeConfigurationRequest second = new ChangeConfigurationRequest("Second", "2");
        handler.send(second);
        verify(transport, timeout(1000)).send(any(), eq(second));

        assertFalse(firstNeverAnswers.isDone());
    }

    @Test
    void aLateCompletionOfAnAbandonedRequestDoesNotDisturbTheNewSessionChain() throws InterruptedException {
        // A drain-chain epoch stops a late (timeout-reaper) completion of an abandoned request forking a
        // second CALL.
        handler.onHeartbeat();
        awaitReady();

        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> f1 = new CompletableFuture<>();
        ChangeConfigurationRequest r1 = new ChangeConfigurationRequest("R1", "1");
        when(transport.send(any(), eq(r1))).thenReturn(f1);
        handler.send(r1);
        verify(transport, timeout(1000)).send(any(), eq(r1));

        handler.onConnected(UUID.randomUUID());
        handler.onHeartbeat();
        awaitReady();

        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> f2 = new CompletableFuture<>();
        ChangeConfigurationRequest r2 = new ChangeConfigurationRequest("R2", "2");
        when(transport.send(any(), eq(r2))).thenReturn(f2);
        handler.send(r2);
        verify(transport, timeout(1000)).send(any(), eq(r2));

        f1.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        ChangeConfigurationRequest r3 = new ChangeConfigurationRequest("R3", "3");
        handler.send(r3);
        verify(transport, org.mockito.Mockito.after(500).never()).send(any(), eq(r3));

        f2.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        verify(transport, timeout(1000)).send(any(), eq(r3));
    }

    @Test
    void aReplyFromTheChargerCountsAsActivity() {
        clearInvocations(callback);

        handler.sendNow(new GetConfigurationRequest(), unbooted());

        verify(callback, timeout(2000)).stateUpdated(eq(new ChannelUID(CP_UID, CHANNEL_LAST_SEEN)), any());
    }

    @Test
    void aChargerThatReconnectsWithoutBootingIsReadyAndGetsItsConfiguration() {
        UUID session = UUID.randomUUID();
        handler.onConnected(session);
        assertFalse(handler.isReady());

        handler.reconnectedWithoutBoot(session);

        assertTrue(handler.isReady());
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void aReplyOnAReplacedSessionDoesNotCountAsActivity() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> pending = new CompletableFuture<>();
        when(transport.send(any(), any())).thenReturn(pending);
        handler.sendNow(new GetConfigurationRequest(), unbooted());
        handler.onConnected(UUID.randomUUID());
        org.mockito.Mockito.clearInvocations(callback);

        pending.complete(org.mockito.Mockito.mock(eu.chargetime.ocpp.model.Confirmation.class));

        verify(callback, org.mockito.Mockito.after(300).never())
                .stateUpdated(eq(new ChannelUID(CP_UID, CHANNEL_LAST_SEEN)), any());
    }

    @Test
    void configurationIsSentWhenAChargerBoots() {
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(2000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        assertEquals(List.of("false"), sentValuesFor("AuthorizeRemoteTxRequests"));
    }

    @Test
    void anAcceptedConfigurationIsNotSentAgainOnTheNextBoot() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(2000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        awaitBootConfigRounds(connector, 1);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        awaitBootConfigRounds(connector, 2);
        verify(transport).send(any(), eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void aRejectedConfigurationIsRetriedOnTheNextBoot() {
        // A Rejected ChangeConfiguration completes normally but has not applied, so the burst must not latch
        // on it.
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            record(invocation.getArgument(1));
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(2000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(2000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void aChargerThatNeverAnswersIsNotRetriedForever() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            record(invocation.getArgument(1));
            return CompletableFuture.failedFuture(new IllegalStateException("no answer"));
        });

        for (int boot = 0; boot < 6; boot++) {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        }

        verify(transport, timeout(3000).atLeast(1)).send(any(), any());
        synchronized (sent) {
            assertTrue(sent.size() <= 3, "attempts must be capped, but saw " + sent.size());
        }
    }

    @Test
    void aSettleDelayedBootConfigDoesNotRunAgainstAReplacementSession() {
        // A bare reconnect sends no fresh BootNotification; the delayed burst keys off the session it was
        // scheduled on.
        OcppServerBridgeHandler serverHandler = mock(OcppServerBridgeHandler.class);
        when(serverHandler.getServerConfig()).thenReturn(serverConfig);
        when(serverHandler.getTransport()).thenReturn(transport);
        when(serverHandler.localAuthListVersion(any(), any())).thenReturn(1);
        Bridge serverThing = mock(Bridge.class);
        when(serverThing.getHandler()).thenReturn(serverHandler);
        Bridge cpThing = mock(Bridge.class);
        when(cpThing.getUID()).thenReturn(CP_UID);
        when(cpThing.getBridgeUID()).thenReturn(SERVER_UID);
        when(cpThing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(cpThing.getConfiguration())
                .thenReturn(new Configuration(Map.of("chargePointId", "charger", "configSettleSeconds", 1)));
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(SERVER_UID)).thenReturn(serverThing);
        OcppChargePointHandler delayed = new OcppChargePointHandler(cpThing);
        delayed.setCallback(callback);
        delayed.initialize();
        delayed.onConnected(UUID.randomUUID());

        delayed.onBootNotification(new BootNotificationRequest("vendor", "model"));
        delayed.onConnected(UUID.randomUUID());

        verify(transport, org.mockito.Mockito.after(2000).never()).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void anAbandonedBootSequenceDoesNotContinueOnAReplacementSession() {
        serverConfig.extraConfig = List.of("VendorKey=42");
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> firstStep = new CompletableFuture<>();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(new GetConfigurationConfirmation());
            }
            return firstStep;
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));

        handler.onConnected(UUID.randomUUID());
        handler.onHeartbeat();

        firstStep.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        verify(transport, org.mockito.Mockito.after(1500).never()).send(any(),
                eq(new ChangeConfigurationRequest("VendorKey", "42")));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("VendorKey", "42")));
    }

    @Test
    void aRequestQueuedOnOneSessionIsNotSentOnItsSuccessor() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> queued = handler
                .send(new ChangeConfigurationRequest("Key", "1")).toCompletableFuture();
        assertFalse(queued.isDone());

        handler.onConnected(UUID.randomUUID());
        assertTrue(queued.isCompletedExceptionally(), "a request queued on a superseded session must fail");

        handler.onHeartbeat();
        verify(transport, org.mockito.Mockito.after(1500).never()).send(any(),
                eq(new ChangeConfigurationRequest("Key", "1")));
    }

    @Test
    void aSettingTheChargerHasForgottenIsSentAgainOnItsNextBoot() {
        serverConfig.extraConfig = List.of("DynamicCircuitCurrent=16");
        reportConfiguration(Map.of("DynamicCircuitCurrent", "40"));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(3000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));
    }

    @Test
    void aSettingTheChargerStillReportsIsNotSentAgain() {
        serverConfig.extraConfig = List.of("DynamicCircuitCurrent=16");
        reportConfiguration(Map.of("DynamicCircuitCurrent", "16", "AuthorizeRemoteTxRequests", "false"));

        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));
        awaitBootConfigRounds(connector, 1);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        awaitBootConfigRounds(connector, 2);
        verify(transport).send(any(), eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));
    }

    @Test
    void aChargerThatNeverAnswersTheReadGetsItsConfigurationSentAgain() {
        // An unreadable configuration is not a confirmation that the charger still holds its settings.
        serverConfig.extraConfig = List.of("DynamicCircuitCurrent=16");
        reportConfiguration(Map.of("DynamicCircuitCurrent", "16", "AuthorizeRemoteTxRequests", "false"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));

        readGoesUnanswered();
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(3000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));
    }

    @Test
    void anUnreadableConfigurationIsStillSentAgainAfterSeveralBoots() {
        // The give-up counter is for a burst the charger refuses, not for one it never got the chance to refuse.
        serverConfig.extraConfig = List.of("DynamicCircuitCurrent=16");
        readGoesUnanswered();
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        for (int boot = 1; boot <= 5; boot++) {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            verify(transport, timeout(3000).times(boot)).send(any(),
                    eq(new ChangeConfigurationRequest("DynamicCircuitCurrent", "16")));
            // a burst ends by refreshing the connector statuses; the next boot must not take it over mid-flight
            verify(connector, timeout(3000).times(boot)).requestStatus();
        }
    }

    @Test
    void aSecondBootTakesOverTheBurstInsteadOfRunningASecondOne() {
        serverConfig.extraConfig = List.of("VendorKey=42");
        CompletableFuture<Confirmation> firstStep = new CompletableFuture<>();
        AtomicBoolean vendorKeyRejected = new AtomicBoolean();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            if (request instanceof ChangeConfigurationRequest change
                    && "AuthorizeRemoteTxRequests".equals(change.getKey())) {
                return firstStep;
            }
            if (request instanceof ChangeConfigurationRequest change && "VendorKey".equals(change.getKey())
                    && vendorKeyRejected.compareAndSet(false, true)) {
                return CompletableFuture
                        .completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        firstStep.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        verify(transport, after(500).times(1)).send(any(), eq(new ChangeConfigurationRequest("VendorKey", "42")));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000).times(3)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void anOvertakenBurstDoesNotUseUpATry() {
        CompletableFuture<Confirmation> firstStep = new CompletableFuture<>();
        AtomicBoolean held = new AtomicBoolean();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            return held.compareAndSet(false, true) ? firstStep
                    : CompletableFuture
                            .completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected));
        });
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        firstStep.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        verify(connector, timeout(3000).times(1)).requestStatus();

        for (int boot = 2; boot <= 4; boot++) {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            verify(connector, timeout(3000).times(boot)).requestStatus();
        }

        // The overtaken burst and the three tries that count.
        verify(transport, after(500).times(4)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        verify(connector, times(4)).requestStatus();
    }

    @Test
    void aBurstThatFailsAndIsOvertakenEveryTimeIsGivenUp() {
        ChangeConfigurationRequest step = new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false");
        List<CompletableFuture<Confirmation>> answers = new CopyOnWriteArrayList<>();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            CompletableFuture<Confirmation> answer = new CompletableFuture<>();
            answers.add(answer);
            return answer;
        });

        for (int boot = 1; boot <= 5; boot++) {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            answers.forEach(
                    answer -> answer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected)));
            if (boot <= 3) {
                verify(transport, timeout(3000).times(boot)).send(any(), eq(step));
            }
        }

        // The fourth may have started before the third was counted.
        verify(transport, after(500).atMost(4)).send(any(), eq(step));
    }

    @Test
    void aBootConfigWriteStillQueuedWhenANewerBootArrivesIsNotSent() {
        ChangeConfigurationRequest write = new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false");
        ChangeConfigurationRequest unrelated = new ChangeConfigurationRequest("Unrelated", "1");
        CompletableFuture<Confirmation> firstRead = new CompletableFuture<>();
        CompletableFuture<Confirmation> unrelatedAnswer = new CompletableFuture<>();
        AtomicBoolean read = new AtomicBoolean();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            if (request instanceof GetConfigurationRequest) {
                return read.compareAndSet(false, true) ? firstRead
                        : CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            return unrelated.equals(request) ? unrelatedAnswer
                    : CompletableFuture
                            .completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), any(GetConfigurationRequest.class));
        handler.send(unrelated);
        firstRead.complete(configurationAnswer(Map.of()));
        verify(transport, timeout(3000)).send(any(), eq(unrelated));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        unrelatedAnswer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(), eq(write));
        verify(transport, after(500).times(1)).send(any(), eq(write));
    }

    @Test
    void anAnswerArrivingWhileANewerBootIsTakenInDoesNotBringTheNextWrite() {
        serverConfig.extraConfig = List.of("VendorKey=42");
        ChangeConfigurationRequest firstWrite = new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false");
        CompletableFuture<Confirmation> firstAnswer = new CompletableFuture<>();
        when(transport.send(any(), eq(firstWrite))).thenReturn(firstAnswer);
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(firstWrite));
        doAnswer(invocation -> {
            firstAnswer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
            verify(transport, never()).send(any(), eq(new ChangeConfigurationRequest("VendorKey", "42")));
            return null;
        }).when(connector).onChargerBooted();

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        assertTrue(firstAnswer.isDone());
    }

    @Test
    void aBootArrivingAsTheReconnectFallbackMakesTheChargerReadyKeepsTheQueueShut() {
        AtomicBoolean booted = new AtomicBoolean();
        handler = new OcppChargePointHandler(handler.getThing()) {
            @Override
            boolean becomeReady(UUID expectedSession, @Nullable BootConfigRun run) {
                if (run != null && booted.compareAndSet(false, true)) {
                    onBootNotification(new BootNotificationRequest("vendor", "model"));
                }
                return super.becomeReady(expectedSession, run);
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        handler.onConnected(session);
        realConnector(1);
        handler.send(new ChangeConfigurationRequest("Key", "1"));

        handler.reconnectedWithoutBoot(session);

        assertTrue(booted.get());
        assertFalse(handler.isReady());
        verify(transport, after(300).never()).send(any(), any());

        handler.onBootConfirmationSent(session);
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("Key", "1")));
        verify(transport, timeout(3000)).send(any(), any(GetConfigurationRequest.class));
        verify(transport, after(300).times(1)).send(any(), any(GetConfigurationRequest.class));
    }

    @Test
    void aBootArrivingWhileTheQueueIsFlushedHoldsBackTheRest() {
        ChangeConfigurationRequest first = new ChangeConfigurationRequest("First", "1");
        ChangeConfigurationRequest second = new ChangeConfigurationRequest("Second", "1");
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.send(first);
        handler.send(second);
        when(transport.send(any(), eq(first))).thenAnswer(invocation -> {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.reconnectedWithoutBoot(session);

        assertFalse(handler.isReady());
        verify(transport, after(300).never()).send(any(), eq(second));
        verify(connector, never()).onChargePointReady();

        handler.onBootConfirmationSent(session);
        verify(transport, timeout(3000)).send(any(), eq(second));
        verify(connector, timeout(3000)).onChargePointReady();
    }

    @Test
    void aBootHoldsBackWhatWaitsBehindAnUnansweredRequest() throws InterruptedException {
        handler.onHeartbeat();
        awaitReady();
        ChangeConfigurationRequest first = new ChangeConfigurationRequest("First", "1");
        ChangeConfigurationRequest older = new ChangeConfigurationRequest("Limit", "older");
        ChangeConfigurationRequest between = new ChangeConfigurationRequest("Limit", "between");
        ChangeConfigurationRequest newer = new ChangeConfigurationRequest("Limit", "newer");
        CompletableFuture<Confirmation> firstResult = new CompletableFuture<>();
        when(transport.send(any(), eq(first))).thenReturn(firstResult);
        // Stays busy with the boot, so its answer and the backstop cannot come in between.
        OcppConnectorHandler busy = mock(OcppConnectorHandler.class);
        doAnswer(invocation -> {
            handler.send(newer);
            firstResult.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
            verify(transport, after(300).never()).send(any(), eq(older));
            return null;
        }).when(busy).onChargerBooted();
        handler.registerConnector(1, busy);
        handler.send(first);
        handler.send(older);
        handler.send(between);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(busy).onChargerBooted();
        handler.onBootConfirmationSent(session);

        verify(transport, timeout(3000)).send(any(), eq(newer));
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(transport);
        order.verify(transport).send(any(), eq(older));
        order.verify(transport).send(any(), eq(between));
        order.verify(transport).send(any(), eq(newer));
    }

    @Test
    void aMessageDoesNotMakeAChargerReadyWhoseBootIsUnanswered() {
        OcppConnectorHandler busy = mock(OcppConnectorHandler.class);
        doAnswer(invocation -> {
            handler.onHeartbeat();
            verify(busy, after(300).never()).onChargePointReady();
            return null;
        }).when(busy).onChargerBooted();
        handler.registerConnector(1, busy);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(busy).onChargerBooted();
        assertFalse(handler.isReady());
        handler.onBootConfirmationSent(session);
        assertTrue(handler.isReady());
    }

    @Test
    void theBackstopOfAnEarlierBootDoesNotAnswerForANewerOne() {
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onBootConfirmationSent(session);
        OcppConnectorHandler busy = mock(OcppConnectorHandler.class);
        java.util.concurrent.atomic.AtomicInteger readyDuringBoot = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation -> {
            Thread.sleep(600);
            readyDuringBoot.set(handler.isReady() ? 1 : 0);
            return null;
        }).when(busy).onChargerBooted();
        handler.registerConnector(1, busy);
        verify(busy, after(500).never()).onChargerBooted();

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(busy).onChargerBooted();
        assertEquals(0, readyDuringBoot.get());
    }

    @Test
    void theStatusRequestsOfTheReconnectFallbackEndWithANewerBoot() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> read = new CompletableFuture<>();
        when(transport.send(any(), any(GetConfigurationRequest.class))).thenReturn(read);
        realConnector(1);
        handler.reconnectedWithoutBoot(session);
        verify(transport, timeout(3000)).send(any(), any(GetConfigurationRequest.class));

        // Overtakes the fallback and stays busy, so nothing the newer boot sends itself is seen here.
        OcppConnectorHandler busy = mock(OcppConnectorHandler.class);
        doAnswer(invocation -> {
            read.complete(configurationAnswer(Map.of()));
            verify(transport, after(300).never()).send(any(), argThat(OcppBootConfigTest::isStatusTrigger));
            return null;
        }).when(busy).onChargerBooted();
        handler.registerConnector(2, busy);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(busy).onChargerBooted();
    }

    @Test
    void anOlderBootStillBeingTakenInLeavesTheTasksOfItsReplacementAlone() {
        UUID replacement = UUID.randomUUID();
        AtomicBoolean replaced = new AtomicBoolean();
        OcppConnectorHandler slow = mock(OcppConnectorHandler.class);
        doAnswer(invocation -> {
            if (replaced.compareAndSet(false, true)) {
                handler.onConnected(replacement);
                handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            }
            return null;
        }).when(slow).onChargerBooted();
        handler.registerConnector(1, slow);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        // No boot confirmation is reported, so this also needs the replacement's readiness backstop.
        verify(transport, timeout(4000)).send(eq(replacement), any(GetConfigurationRequest.class));
        verify(transport, timeout(3000)).send(eq(replacement),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void theReconnectFallbackLeavesAnAcceptedBootAlone() {
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        handler.reconnectedWithoutBoot(session);

        assertFalse(handler.isReady());
        handler.onBootConfirmationSent(session);
        verify(transport, timeout(3000)).send(any(), any(GetConfigurationRequest.class));
        verify(transport, after(500).times(1)).send(any(), any(GetConfigurationRequest.class));
    }

    @Test
    void aMeasurandNegotiationCutShortByABootDoesNotUseUpATry() throws InterruptedException {
        String full = "Energy.Active.Import.Register,Power.Active.Import,Temperature";
        String shorter = "Energy.Active.Import.Register,Power.Active.Import";
        serverConfig.meterValuesData = full;
        serverConfig.disableRemoteTxAuthorization = false;
        ChangeConfigurationRequest first = new ChangeConfigurationRequest("MeterValuesSampledData", full);
        List<CompletableFuture<Confirmation>> answers = new CopyOnWriteArrayList<>();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            if (first.equals(request)) {
                CompletableFuture<Confirmation> answer = new CompletableFuture<>();
                answers.add(answer);
                return answer;
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        for (int boot = 1; boot <= 5; boot++) {
            handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
            answers.forEach(
                    answer -> answer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected)));
            awaitSize(answers, boot);
        }
        answers.forEach(answer -> answer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected)));

        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("MeterValuesSampledData", shorter)));
    }

    @Test
    void anOvertakenBurstDoesNotKeepNegotiatingMeasurands() {
        String full = "Energy.Active.Import.Register,Power.Active.Import,Temperature";
        String shorter = "Energy.Active.Import.Register,Power.Active.Import";
        serverConfig.meterValuesData = full;
        serverConfig.disableRemoteTxAuthorization = false;
        CompletableFuture<Confirmation> firstAnswer = new CompletableFuture<>();
        AtomicBoolean held = new AtomicBoolean();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of()));
            }
            if (request instanceof ChangeConfigurationRequest change && "MeterValuesSampledData".equals(change.getKey())
                    && change.getValue().contains("Temperature")) {
                return held.compareAndSet(false, true) ? firstAnswer
                        : CompletableFuture
                                .completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("MeterValuesSampledData", full)));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        firstAnswer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Rejected));

        verify(transport, timeout(3000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("MeterValuesSampledData", full)));
        verify(transport, after(500).times(1)).send(any(),
                eq(new ChangeConfigurationRequest("MeterValuesSampledData", shorter)));
    }

    /** The charger stays silent on GetConfiguration but answers everything else. */
    private void readGoesUnanswered() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.failedFuture(new TimeoutException("no response"));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
    }

    @Test
    void connectorsAreToldOnceAConfigurationReadAfterReadinessReportsTheUnits() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> configuration = new CompletableFuture<>();
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            if (request instanceof GetConfigurationRequest) {
                return configuration;
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        handler.reconnectedWithoutBoot(session);
        verify(connector, timeout(3000)).onChargePointReady();
        verify(connector, never()).onCapabilitiesRead();

        configuration.complete(configurationAnswer(Map.of("ChargingScheduleAllowedChargingRateUnit", "Power")));

        verify(connector, timeout(3000)).onCapabilitiesRead();
        assertEquals(java.util.Optional.of(false), handler.getCapabilities().allowsCurrentUnit());
    }

    @Test
    void aFailedConfigurationReadLeavesTheLimitsAsSent() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("no answer"));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        handler.reconnectedWithoutBoot(session);

        verify(connector, timeout(3000)).requestStatus();
        verify(connector, never()).onCapabilitiesRead();
    }

    private static GetConfigurationConfirmation configurationAnswer(Map<String, String> keys) {
        GetConfigurationConfirmation answer = new GetConfigurationConfirmation();
        answer.setConfigurationKey(keys.entrySet().stream().map(entry -> {
            KeyValueType value = new KeyValueType(entry.getKey(), false);
            value.setValue(entry.getValue());
            return value;
        }).toArray(KeyValueType[]::new));
        return answer;
    }

    private void reportConfiguration(Map<String, String> keys) {
        GetConfigurationConfirmation answer = configurationAnswer(keys);
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            if (request instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(answer);
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
    }

    @Test
    void aChangedConfigurationIsSentAgainOnTheNextBoot() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
        awaitBootConfigRounds(connector, 1);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        awaitBootConfigRounds(connector, 2);
        verify(transport).send(any(), eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));

        serverConfig.extraConfig = List.of("VendorKey=42");
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), eq(new ChangeConfigurationRequest("VendorKey", "42")));
        verify(transport, timeout(3000).times(2)).send(any(),
                eq(new ChangeConfigurationRequest("AuthorizeRemoteTxRequests", "false")));
    }

    @Test
    void nothingIsSentWhileTheBootNotificationIsBeingHandled() {
        // The library sends the boot confirmation only after the handler returns; a send from inside arrives
        // first.
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, org.mockito.Mockito.never()).send(any(), any());
        verify(connector, org.mockito.Mockito.never()).onChargePointReady();

        verify(transport, timeout(3000).atLeastOnce()).send(any(), any());
        verify(connector, timeout(3000)).onChargePointReady();
    }

    @Test
    void aListReducedForSampledDataDoesNotNarrowAlignedData() {
        // Sampled and aligned data may take different measurands; negotiating one key must not shrink the
        // other's list.
        serverConfig.meterValuesData = "Energy.Active.Import.Register,Power.Active.Import,Temperature";
        serverConfig.disableRemoteTxAuthorization = false;
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            boolean rejected = request instanceof ChangeConfigurationRequest change
                    && "MeterValuesSampledData".equals(change.getKey()) && change.getValue() != null
                    && change.getValue().contains("Temperature");
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(
                    rejected ? ConfigurationStatus.Rejected : ConfigurationStatus.Accepted));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(3000).atLeastOnce()).send(any(),
                argThat(r -> r instanceof ChangeConfigurationRequest c && "MeterValuesAlignedData".equals(c.getKey())));
        List<String> aligned = sentValuesFor("MeterValuesAlignedData");
        assertEquals("Energy.Active.Import.Register,Power.Active.Import,Temperature", aligned.get(0),
                "the aligned negotiation must start from the full configured list");
    }

    @Test
    void aRejectedMeasurandIsDroppedUntilTheChargerAcceptsTheList() {
        serverConfig.meterValuesData = "Energy.Active.Import.Register,Power.Active.Import,Temperature";
        serverConfig.disableRemoteTxAuthorization = false;
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(1);
            record(request);
            boolean rejected = request instanceof ChangeConfigurationRequest change && change.getValue() != null
                    && change.getValue().contains("Temperature");
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(
                    rejected ? ConfigurationStatus.Rejected : ConfigurationStatus.Accepted));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(3000)).send(any(),
                argThat(r -> r instanceof ChangeConfigurationRequest c && "MeterValuesSampledData".equals(c.getKey())
                        && "Energy.Active.Import.Register,Power.Active.Import".equals(c.getValue())));
        List<String> tried = sentValuesFor("MeterValuesSampledData");
        assertEquals("Energy.Active.Import.Register,Power.Active.Import,Temperature", tried.get(0));
        assertEquals("Energy.Active.Import.Register,Power.Active.Import", tried.get(tried.size() - 1),
                "the rejected measurand should have been dropped");
    }

    @Test
    void aDefaultBootWithNoStepsHoldsTheStatusRefreshUntilReadiness() {
        serverConfig.disableRemoteTxAuthorization = false;
        serverConfig.meterValuesData = "";
        realConnector(1);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, org.mockito.Mockito.after(600).never()).send(any(), any());

        handler.onHeartbeat();
        verify(transport, timeout(2000)).send(any(), argThat(OcppBootConfigTest::isStatusTrigger));
    }

    @Test
    void anUndiscoveredConnectorIsTriggeredToAppearAfterBoot() {
        serverConfig.disableRemoteTxAuthorization = false;
        serverConfig.meterValuesData = "";
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request req = invocation.getArgument(1);
            if (req instanceof GetConfigurationRequest) {
                eu.chargetime.ocpp.model.core.KeyValueType count = new eu.chargetime.ocpp.model.core.KeyValueType(
                        "NumberOfConnectors", Boolean.TRUE);
                count.setValue("1");
                GetConfigurationConfirmation conf = new GetConfigurationConfirmation();
                conf.setConfigurationKey(new eu.chargetime.ocpp.model.core.KeyValueType[] { count });
                return CompletableFuture.completedFuture(conf);
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(), argThat(r -> isStatusTrigger(r) && Integer.valueOf(1)
                .equals(((eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest) r).getConnectorId())));
    }

    @Test
    void learningACardAddsItToTheLocalAuthList() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request req = invocation.getArgument(1);
            if (req instanceof GetConfigurationRequest) {
                eu.chargetime.ocpp.model.core.KeyValueType profiles = new eu.chargetime.ocpp.model.core.KeyValueType(
                        "SupportedFeatureProfiles", Boolean.TRUE);
                profiles.setValue("Core,LocalAuthListManagement,RemoteTrigger");
                GetConfigurationConfirmation conf = new GetConfigurationConfirmation();
                conf.setConfigurationKey(new eu.chargetime.ocpp.model.core.KeyValueType[] { profiles });
                return CompletableFuture.completedFuture(conf);
            }
            if (req instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest) {
                return CompletableFuture
                        .completedFuture(new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "learn-card"),
                org.openhab.core.library.types.OnOffType.ON);
        handler.onAuthorized("RFID-LEARN");
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest s
                        && s.getUpdateType() == eu.chargetime.ocpp.model.localauthlist.UpdateType.Full
                        && s.getLocalAuthorizationList() != null && s.getLocalAuthorizationList().length == 1
                        && "RFID-LEARN".equals(s.getLocalAuthorizationList()[0].getIdTag())));
    }

    @Test
    void localAuthListIsNotSentWhenTheChargerLacksTheProfile() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request req = invocation.getArgument(1);
            if (req instanceof GetConfigurationRequest) {
                eu.chargetime.ocpp.model.core.KeyValueType profiles = new eu.chargetime.ocpp.model.core.KeyValueType(
                        "SupportedFeatureProfiles", Boolean.TRUE);
                profiles.setValue("Core,RemoteTrigger");
                GetConfigurationConfirmation conf = new GetConfigurationConfirmation();
                conf.setConfigurationKey(new eu.chargetime.ocpp.model.core.KeyValueType[] { profiles });
                return CompletableFuture.completedFuture(conf);
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, org.mockito.Mockito.after(600).never()).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest));
    }

    @Test
    void theLocalAuthListChannelDrivesTheListSentOnBoot() {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request req = invocation.getArgument(1);
            if (req instanceof GetConfigurationRequest) {
                eu.chargetime.ocpp.model.core.KeyValueType profiles = new eu.chargetime.ocpp.model.core.KeyValueType(
                        "SupportedFeatureProfiles", Boolean.TRUE);
                profiles.setValue("Core,LocalAuthListManagement");
                GetConfigurationConfirmation conf = new GetConfigurationConfirmation();
                conf.setConfigurationKey(new eu.chargetime.ocpp.model.core.KeyValueType[] { profiles });
                return CompletableFuture.completedFuture(conf);
            }
            if (req instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest) {
                return CompletableFuture
                        .completedFuture(new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });

        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A, RFID-B"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest s
                        && s.getLocalAuthorizationList() != null && s.getLocalAuthorizationList().length == 2));
    }

    @Test
    void aListEditedWhileTheChargerWasOfflineReachesItOnReconnect() {
        chargerKeepingItsLocalList(0);
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();
        verify(transport, timeout(2000)).send(any(), argThat(r -> sentList(r, "RFID-A")));

        handler.onDisconnected(session);
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-B"));
        chargerKeepingItsLocalList(1);
        when(serverHandler.localAuthListVersion(any(), any())).thenReturn(2);
        session = UUID.randomUUID();
        handler.onConnected(session);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(), argThat(r -> sentList(r, "RFID-B")));
    }

    @Test
    void aListClearedWhileOfflineIsSentEmptyOnceTheBindingHadProvisionedIt() {
        chargerKeepingItsLocalList(1);
        when(serverHandler.hasProvisionedLocalAuthList("charger")).thenReturn(true);
        when(serverHandler.localAuthListVersion(any(), any())).thenReturn(2);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(), argThat(r -> sentList(r)));
    }

    @Test
    void aClearedListIsNotResentOnceTheChargerReportsItEmpty() {
        chargerKeepingItsLocalList(0);
        when(serverHandler.hasProvisionedLocalAuthList("charger")).thenReturn(true);
        when(serverHandler.localAuthListVersion(any(), any())).thenReturn(2);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, timeout(2000)).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest));
        verify(transport, org.mockito.Mockito.after(1000).never()).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest));
    }

    @Test
    void anEmptyListLeavesAChargerTheBindingNeverProvisionedAlone() {
        chargerKeepingItsLocalList(5);
        when(serverHandler.hasProvisionedLocalAuthList("charger")).thenReturn(false);

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        handler.onHeartbeat();

        verify(transport, org.mockito.Mockito.after(1500).never()).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest));
    }

    @Test
    void aMatchingVersionFromAnotherBackendIsReplaced() {
        chargerKeepingItsLocalList(1);
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(2000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
        verify(serverHandler, timeout(2000)).localAuthListInstalled("charger", 1);
    }

    @Test
    void aListThisBindingInstalledIsNotSentAgain() {
        chargerKeepingItsLocalList(1);
        when(serverHandler.isLocalAuthListInstalled("charger", 1)).thenReturn(true);
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(2000)).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest));
        verify(transport, org.mockito.Mockito.after(1000).never()).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest));
    }

    @Test
    void aListTheChargerRefusedIsNotRecordedAsInstalled() {
        chargerKeepingItsLocalList(1);
        when(transport.send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest)))
                .thenReturn(CompletableFuture
                        .completedFuture(new eu.chargetime.ocpp.model.localauthlist.SendLocalListConfirmation(
                                eu.chargetime.ocpp.model.localauthlist.UpdateStatus.Failed)));
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(transport, timeout(2000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
        verify(serverHandler, org.mockito.Mockito.after(500).never()).localAuthListInstalled(any(),
                org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void aListVersionAnsweredAfterANewerBootDoesNotBringTheListTwice() {
        chargerKeepingItsLocalList(0);
        CompletableFuture<Confirmation> firstAnswer = new CompletableFuture<>();
        when(transport.send(any(), argThat(OcppBootConfigTest::asksListVersion))).thenReturn(firstAnswer)
                .thenReturn(CompletableFuture.completedFuture(
                        new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0)));
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), argThat(OcppBootConfigTest::asksListVersion));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        firstAnswer.complete(new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0));

        verify(transport, timeout(3000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
        verify(transport, after(500).times(1)).send(any(), argThat(r -> sentList(r, "RFID-A")));
    }

    @Test
    void aListVersionRequestStillQueuedWhenANewerBootArrivesIsNotSent() {
        chargerKeepingItsLocalList(0);
        ChangeConfigurationRequest unrelated = new ChangeConfigurationRequest("Unrelated", "1");
        CompletableFuture<Confirmation> unrelatedAnswer = new CompletableFuture<>();
        CompletableFuture<Confirmation> firstRead = new CompletableFuture<>();
        when(transport.send(any(), any(GetConfigurationRequest.class))).thenReturn(firstRead)
                .thenReturn(CompletableFuture.completedFuture(
                        configurationAnswer(Map.of("SupportedFeatureProfiles", "Core,LocalAuthListManagement"))));
        when(transport.send(any(), eq(unrelated))).thenReturn(unrelatedAnswer);
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), any(GetConfigurationRequest.class));
        handler.send(unrelated);
        firstRead.complete(configurationAnswer(Map.of("SupportedFeatureProfiles", "Core,LocalAuthListManagement")));
        verify(transport, timeout(3000)).send(any(), eq(unrelated));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        unrelatedAnswer.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
        verify(transport, after(500).times(1)).send(any(), argThat(OcppBootConfigTest::asksListVersion));
    }

    @Test
    void aListChangedByHandIsStillSentAfterANewerBoot() {
        chargerKeepingItsLocalList(0);
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        // Asked for once the boot configuration is through, so the charger is ready and its list support known.
        verify(connector, timeout(3000)).requestStatus();
        CompletableFuture<Confirmation> answer = new CompletableFuture<>();
        when(transport.send(any(), argThat(OcppBootConfigTest::asksListVersion))).thenReturn(answer);
        // The newer boot finds no list support, so only the change itself can bring the list.
        when(transport.send(any(), any(GetConfigurationRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(configurationAnswer(Map.of())));
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        verify(transport, timeout(3000)).send(any(), argThat(OcppBootConfigTest::asksListVersion));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        answer.complete(new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0));

        verify(transport, timeout(3000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
    }

    @Test
    void aListWithdrawnByANewerBootIsSentEvenWhenThatBootCannotReadTheConfiguration() {
        chargerKeepingItsLocalList(0);
        CompletableFuture<Confirmation> firstAnswer = new CompletableFuture<>();
        when(transport.send(any(), argThat(OcppBootConfigTest::asksListVersion))).thenReturn(firstAnswer)
                .thenReturn(CompletableFuture.completedFuture(
                        new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0)));
        handler.handleCommand(new org.openhab.core.thing.ChannelUID(CP_UID, "local-auth-list"),
                new org.openhab.core.library.types.StringType("RFID-A"));
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        verify(transport, timeout(3000)).send(any(), argThat(OcppBootConfigTest::asksListVersion));
        when(transport.send(any(), any(GetConfigurationRequest.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("no answer")));

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        firstAnswer.complete(new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(0));

        verify(transport, timeout(3000)).send(any(), argThat(r -> sentList(r, "RFID-A")));
    }

    private static boolean asksListVersion(Request request) {
        return request instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest;
    }

    /** Supports a local list, holds {@code version}, and still reports the boot setting, so a reboot skips it. */
    private void chargerKeepingItsLocalList(int version) {
        when(transport.send(any(), any())).thenAnswer(invocation -> {
            Request req = invocation.getArgument(1);
            record(req);
            if (req instanceof GetConfigurationRequest) {
                return CompletableFuture.completedFuture(configurationAnswer(Map.of("SupportedFeatureProfiles",
                        "Core,LocalAuthListManagement", "AuthorizeRemoteTxRequests", "false")));
            }
            if (req instanceof eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest) {
                return CompletableFuture.completedFuture(
                        new eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation(version));
            }
            if (req instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest) {
                return CompletableFuture
                        .completedFuture(new eu.chargetime.ocpp.model.localauthlist.SendLocalListConfirmation(
                                eu.chargetime.ocpp.model.localauthlist.UpdateStatus.Accepted));
            }
            return CompletableFuture.completedFuture(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));
        });
    }

    private static boolean sentList(Request request, String... tags) {
        if (!(request instanceof eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest list)) {
            return false;
        }
        eu.chargetime.ocpp.model.localauthlist.AuthorizationData[] data = list.getLocalAuthorizationList();
        String[] sentTags = data == null ? new String[0]
                : java.util.Arrays.stream(data).map(d -> d.getIdTag()).toArray(String[]::new);
        return java.util.Arrays.equals(sentTags, tags);
    }

    /** A round has asked for the connector statuses once its settings are recorded as applied. */
    private static void awaitBootConfigRounds(OcppConnectorHandler connector, int rounds) {
        verify(connector, timeout(3000).times(rounds)).requestStatus();
    }

    private OcppChargePointHandler.BootConfigRun unbooted() {
        return new OcppChargePointHandler.BootConfigRun(session, 0);
    }

    private static boolean isStatusTrigger(Request request) {
        return request instanceof eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest trigger && trigger
                .getRequestedMessage() == eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType.StatusNotification;
    }

    private CompletableFuture<eu.chargetime.ocpp.model.Confirmation> holdTheQueue() {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> inFlight = new CompletableFuture<>();
        ChangeConfigurationRequest first = new ChangeConfigurationRequest("First", "1");
        when(transport.send(any(), eq(first))).thenReturn(inFlight);
        handler.send(first);
        verify(transport, timeout(3000)).send(any(), eq(first));
        return inFlight;
    }

    private OcppConnectorHandler chargingConnector(int transactionId) throws InterruptedException {
        OcppConnectorHandler connector = realConnector(1);
        handler.onBootConfirmationSent(session);
        awaitReady();
        connector.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 0,
                java.time.ZonedDateTime.parse("2026-12-27T10:00:00Z")), transactionId, connector.outlet());
        return connector;
    }

    private void command(OcppConnectorHandler connector, org.openhab.core.library.types.OnOffType onOff) {
        connector.handleCommand(new org.openhab.core.thing.ChannelUID(connector.getThing().getUID(), CHANNEL_CHARGING),
                onOff);
    }

    private static Request aStopOf(int transactionId) {
        return argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStopTransactionRequest stop
                && stop.getTransactionId() == transactionId);
    }

    @Test
    void aStopWaitingBehindAnotherRequestIsSent() throws InterruptedException {
        OcppConnectorHandler connector = chargingConnector(7);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> inFlight = holdTheQueue();
        command(connector, org.openhab.core.library.types.OnOffType.OFF);
        verify(transport, never()).send(any(), aStopOf(7));

        inFlight.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(), aStopOf(7));
    }

    @Test
    void aStartWithdrawsAStopWaitingBehindAnotherRequest() throws InterruptedException {
        OcppConnectorHandler connector = chargingConnector(7);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> inFlight = holdTheQueue();
        command(connector, org.openhab.core.library.types.OnOffType.OFF);
        command(connector, org.openhab.core.library.types.OnOffType.ON);

        inFlight.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(),
                argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest));
        verify(transport, never()).send(any(), aStopOf(7));
    }

    @Test
    void aRetriedStopPastItsDeadlineIsNotSentWhenItsTurnComes() throws InterruptedException {
        OcppConnectorHandler connector = chargingConnector(7);
        when(transport.send(any(), aStopOf(7))).thenReturn(CompletableFuture.failedFuture(new TimeoutException()));
        command(connector, org.openhab.core.library.types.OnOffType.OFF);
        verify(transport, timeout(3000)).send(any(), aStopOf(7));
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> inFlight = holdTheQueue();
        connector.onChargePointReady();
        connector.unansweredStopMillis = -1;
        ChangeConfigurationRequest last = new ChangeConfigurationRequest("Last", "1");
        handler.send(last);

        inFlight.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(), eq(last));
        verify(transport).send(any(), aStopOf(7));
    }

    @Test
    void aStopWhoseChargeEndedMeanwhileIsNotSent() throws InterruptedException {
        OcppConnectorHandler connector = chargingConnector(7);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> inFlight = holdTheQueue();
        command(connector, org.openhab.core.library.types.OnOffType.OFF);
        connector.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 0,
                java.time.ZonedDateTime.parse("2026-12-27T11:00:00Z")), 8, connector.outlet());
        ChangeConfigurationRequest last = new ChangeConfigurationRequest("Last", "1");
        handler.send(last);

        inFlight.complete(new ChangeConfigurationConfirmation(ConfigurationStatus.Accepted));

        verify(transport, timeout(3000)).send(any(), eq(last));
        verify(transport, never()).send(any(), aStopOf(7));
    }

    private OcppConnectorHandler realConnector(int connectorId) {
        Bridge cpBridge = mock(Bridge.class);
        when(cpBridge.getHandler()).thenReturn(handler);
        Thing connThing = mock(Thing.class);
        when(connThing.getUID()).thenReturn(new ThingUID(THING_TYPE_CONNECTOR, "server", "charger", "c" + connectorId));
        when(connThing.getThingTypeUID()).thenReturn(THING_TYPE_CONNECTOR);
        when(connThing.getBridgeUID()).thenReturn(CP_UID);
        when(connThing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", connectorId)));
        when(connThing.getChannels()).thenReturn(List.of());
        when(connThing.getProperties()).thenReturn(Map.of());
        ThingHandlerCallback connCallback = mock(ThingHandlerCallback.class);
        when(connCallback.getBridge(CP_UID)).thenReturn(cpBridge);
        OcppConnectorHandler connector = new OcppConnectorHandler(connThing);
        connector.setCallback(connCallback);
        connector.initialize();
        return connector;
    }
}
