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
package org.openhab.binding.ocpp.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.time.ZonedDateTime;
import java.util.OptionalInt;
import java.util.UUID;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import eu.chargetime.ocpp.model.core.BootNotificationRequest;
import eu.chargetime.ocpp.model.core.ChargePointErrorCode;
import eu.chargetime.ocpp.model.core.ChargePointStatus;
import eu.chargetime.ocpp.model.core.MeterValuesRequest;
import eu.chargetime.ocpp.model.core.StartTransactionRequest;
import eu.chargetime.ocpp.model.core.StatusNotificationRequest;
import eu.chargetime.ocpp.model.core.StopTransactionRequest;

/**
 * Tests how {@link OcppChargePointHandler} routes a charger's messages to its connectors, and how it
 * tracks transactions.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null" })
class OcppChargePointHandlerTest {

    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");

    private @NonNullByDefault({}) OcppChargePointHandler handler;
    private @NonNullByDefault({}) OcppConnectorHandler connector1;
    private @NonNullByDefault({}) OcppConnectorHandler connector2;

    @BeforeEach
    void setUp() {
        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(THING_UID);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        handler = new OcppChargePointHandler(bridge);
        handler.setCallback(mock(ThingHandlerCallback.class));

        connector1 = mock(OcppConnectorHandler.class);
        connector2 = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector1);
        handler.registerConnector(2, connector2);
    }

    private static StartTransactionRequest start(int connectorId) {
        return new StartTransactionRequest(connectorId, "tag", 0, ZonedDateTime.now(java.time.ZoneOffset.UTC));
    }

    private static StopTransactionRequest stop(int transactionId) {
        return new StopTransactionRequest(0, ZonedDateTime.now(java.time.ZoneOffset.UTC), transactionId);
    }

    @Test
    void theLowestChargePointMaxConnectorOwnsTheCap() {
        when(connector1.sendsChargePointMax()).thenReturn(true);
        when(connector2.sendsChargePointMax()).thenReturn(true);

        assertEquals(OptionalInt.of(1), handler.chargePointMaxOwner());
    }

    @Test
    void aSingleChargePointMaxConnectorOwnsTheCapWhateverItsNumber() {
        when(connector2.sendsChargePointMax()).thenReturn(true);

        assertEquals(OptionalInt.of(2), handler.chargePointMaxOwner());
    }

    @Test
    void messagesReachTheConnectorTheyNameAndNoOther() {
        handler.onStatusNotification(
                new StatusNotificationRequest(2, ChargePointErrorCode.NoError, ChargePointStatus.Charging));

        verify(connector2).onStatusNotification(any(), anyInt());
        verify(connector1, never()).onStatusNotification(any(), anyInt());
    }

    @Test
    void removingADuplicateConnectorThingLeavesTheOtherRouted() {
        OcppConnectorHandler first = mock(OcppConnectorHandler.class);
        OcppConnectorHandler second = mock(OcppConnectorHandler.class);
        handler.registerConnector(2, first);
        handler.registerConnector(2, second);
        handler.unregisterConnector(2, first);

        handler.onStatusNotification(
                new StatusNotificationRequest(2, ChargePointErrorCode.NoError, ChargePointStatus.Charging));

        verify(second).onStatusNotification(any(), anyInt());
    }

    @Test
    void aThingIsRoutedOnlyForTheConnectorItRegisteredLast() {
        OcppConnectorHandler moved = mock(OcppConnectorHandler.class);
        handler.registerConnector(3, moved);
        handler.registerConnector(4, moved);

        handler.onStatusNotification(
                new StatusNotificationRequest(3, ChargePointErrorCode.NoError, ChargePointStatus.Charging));

        handler.onMeterValues(new MeterValuesRequest(3));

        verify(moved, never()).onStatusNotification(any(), anyInt());
        verify(moved, never()).onMeterValues(any(), anyInt());
    }

    @Test
    void chargePointWideMessagesAreNotRoutedToAConnector() {
        // Connector 0 addresses the charge point itself, so there is no connector to hand it to.
        handler.onStatusNotification(
                new StatusNotificationRequest(0, ChargePointErrorCode.NoError, ChargePointStatus.Available));
        handler.onMeterValues(new MeterValuesRequest(0));

        verify(connector1, never()).onStatusNotification(any(), anyInt());
        verify(connector1, never()).onMeterValues(any(), anyInt());
        verify(connector2, never()).onStatusNotification(any(), anyInt());
    }

    @Test
    void aStoppedTransactionIsReportedToTheConnectorThatOwnsIt() {
        handler.onStartTransaction(start(1), 100);
        handler.onStartTransaction(start(2), 200);

        handler.onStopTransaction(stop(200));

        verify(connector2).onTransactionStopped(any(), anyInt());
        verify(connector1, never()).onTransactionStopped(any(), anyInt());
    }

    @Test
    void aTransactionThatWasNeverStoppedIsDiscardedWhenTheNextOneStarts() {
        // A connector runs one transaction at a time; a new start discards a prior one whose StopTransaction
        // was lost.
        handler.onStartTransaction(start(1), 100);
        handler.onStartTransaction(start(1), 101);

        handler.onStopTransaction(stop(100));

        verify(connector1, never()).onTransactionStopped(any(), anyInt());

        handler.onStopTransaction(stop(101));
        verify(connector1).onTransactionStopped(any(), anyInt());
    }

    @Test
    void aStopThatArrivesAfterTheConnectorReportedAvailableStillReachesIt() {
        handler.onStartTransaction(start(1), 100);
        handler.transactionCompleted(100);

        handler.onStopTransaction(stop(100));

        verify(connector1).onTransactionStopped(any(), anyInt());
    }

    @Test
    void anUnknownTransactionIdIsIgnored() {
        handler.onStopTransaction(stop(999));

        verify(connector1, never()).onTransactionStopped(any(), anyInt());
        verify(connector2, never()).onTransactionStopped(any(), anyInt());
    }

    @Test
    void aTransactionOnAConnectorThatHasNoThingIsIgnored() {
        handler.onStartTransaction(start(7), 300);

        verify(connector1, never()).onTransactionStarted(any(), anyInt(), anyInt());
        verify(connector2, never()).onTransactionStarted(any(), anyInt(), anyInt());
    }

    private void awaitReady() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (!handler.isReady() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(handler.isReady(), "charge point should have become ready");
    }

    @Test
    void aChargePointIsNotReadyUntilItHasBooted() throws InterruptedException {
        handler.onConnected(UUID.randomUUID());
        assertFalse(handler.isReady(), "a just-connected charger has not booted yet");

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));
        assertFalse(handler.isReady(), "not ready while the boot notification is still being handled");
        awaitReady();
    }

    @Test
    void theBootConfirmationLeavingTheTransportMakesItReadyWithoutWaitingForTheBackstop() {
        UUID session = UUID.randomUUID();
        handler.onConnected(session);
        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        handler.onBootConfirmationSent(session);

        assertTrue(handler.isReady(), "readiness must not wait on the scheduled backstop");
        verify(connector1).onChargePointReady();
        verify(connector2).onChargePointReady();
    }

    @Test
    void aStaleSessionsBootConfirmationDoesNotMakeAReconnectedChargerReady() {
        UUID stale = UUID.randomUUID();
        handler.onConnected(stale);
        handler.onDisconnected(stale);
        handler.onConnected(UUID.randomUUID());

        handler.onBootConfirmationSent(stale);

        assertFalse(handler.isReady(), "a confirmation from the previous session says nothing about this one");
    }

    @Test
    void aBootNotificationTellsTheConnectorsTheChargerRestarted() {
        handler.onConnected(UUID.randomUUID());

        handler.onBootNotification(new BootNotificationRequest("vendor", "model"));

        verify(connector1).onChargerBooted();
        verify(connector2).onChargerBooted();
    }

    @Test
    void aChargerThatOnlyReopensItsSocketDidNotRestart() {
        // Readiness is reached by a reconnect, or here by a plain heartbeat, so it says nothing about a reboot.
        handler.onConnected(UUID.randomUUID());

        handler.onHeartbeat();

        verify(connector1, org.mockito.Mockito.timeout(2000)).onChargePointReady();
        verify(connector1, never()).onChargerBooted();
        verify(connector2, never()).onChargerBooted();
    }

    @Test
    void becomingReadyReleasesConnectorsThatDeferredASend() {
        handler.onConnected(UUID.randomUUID());
        // A heartbeat also proves the charger booted (socket reopened, no fresh BootNotification); release is
        // async.
        handler.onHeartbeat();

        verify(connector1, org.mockito.Mockito.timeout(2000)).onChargePointReady();
        verify(connector2, org.mockito.Mockito.timeout(2000)).onChargePointReady();
    }

    @Test
    void aDisconnectMakesItNotReadyAgain() throws InterruptedException {
        UUID session = UUID.randomUUID();
        handler.onConnected(session);
        handler.onHeartbeat();
        awaitReady();

        handler.onDisconnected(session);
        assertFalse(handler.isReady(), "a disconnected charger is not ready");
    }
}
