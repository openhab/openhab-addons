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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import eu.chargetime.ocpp.model.core.StartTransactionRequest;
import eu.chargetime.ocpp.model.core.StopTransactionRequest;

/**
 * Tests that transaction state survives an openHAB restart, persisted through the server bridge.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null" })
class OcppTransactionRecoveryTest {

    private static final ThingUID SERVER_UID = new ThingUID(THING_TYPE_SERVER, "server");
    private static final ThingUID CP_UID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");

    private @NonNullByDefault({}) OcppServerBridgeHandler server;
    private @NonNullByDefault({}) OcppChargePointHandler handler;

    @BeforeEach
    void setUp() {
        server = mock(OcppServerBridgeHandler.class);
        when(server.getServerConfig())
                .thenReturn(new org.openhab.binding.ocpp.internal.config.OcppServerConfiguration());

        Bridge serverThing = mock(Bridge.class);
        when(serverThing.getHandler()).thenReturn(server);

        Bridge cpThing = mock(Bridge.class);
        when(cpThing.getUID()).thenReturn(CP_UID);
        when(cpThing.getBridgeUID()).thenReturn(SERVER_UID);
        when(cpThing.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(cpThing.getConfiguration()).thenReturn(new Configuration(Map.of("chargePointId", "charger")));

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(SERVER_UID)).thenReturn(serverThing);

        handler = new OcppChargePointHandler(cpThing);
        handler.setCallback(callback);
        handler.initialize();
    }

    private static StartTransactionRequest start(int connectorId) {
        return new StartTransactionRequest(connectorId, "tag", 0, ZonedDateTime.now(java.time.ZoneOffset.UTC));
    }

    private static StopTransactionRequest stop(int transactionId) {
        return new StopTransactionRequest(0, ZonedDateTime.now(java.time.ZoneOffset.UTC), transactionId);
    }

    @Test
    void aStartedTransactionIsRoutedToItsConnector() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);

        handler.onStartTransaction(start(1), 100);

        verify(connector).onTransactionStarted(any(), org.mockito.ArgumentMatchers.eq(100),
                org.mockito.ArgumentMatchers.anyInt());
        verify(server, org.mockito.Mockito.never()).rememberTransaction(org.mockito.ArgumentMatchers.anyInt(), any(),
                org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    void aStopAfterARestartRecoversTheConnectorFromThePersistedMapping() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        when(server.transactionConnector(100, "charger")).thenReturn(1);

        handler.onStopTransaction(stop(100));

        verify(connector).onTransactionStopped(any(), org.mockito.ArgumentMatchers.anyInt());
        verify(server).forgetTransaction(100);
    }

    @Test
    void aStopDoesNotFollowAThingThatMovedToAnotherConnector() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onStartTransaction(start(1), 100);
        when(server.transactionConnector(100, "charger")).thenReturn(1);
        handler.unregisterConnector(1, connector);
        when(connector.outlet()).thenReturn(1);
        handler.registerConnector(2, connector);

        handler.onStopTransaction(stop(100));

        verify(connector, never()).onTransactionStopped(any(), org.mockito.ArgumentMatchers.eq(1));
        verify(server).forgetTransaction(100);
    }

    @Test
    void aStopAlreadyOnItsWayWhenTheThingMovesLeavesTheTransactionOfTheNewConnector() {
        when(server.transactionConnector(100, "charger")).thenReturn(1);
        when(server.openTransactionFor("charger", 2)).thenReturn(200);
        ThingHandlerCallback connectorCallback = mock(ThingHandlerCallback.class);
        OcppConnectorHandler connector = realConnector(1, connectorCallback);
        handler.onStartTransaction(start(1), 100);
        doAnswer(invocation -> {
            when(connector.getThing().getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 2)));
            connector.thingUpdated(connector.getThing());
            return null;
        }).when(server).forgetTransaction(100);

        handler.onStopTransaction(stop(100));

        List<?> ids = transactionIds(connectorCallback);
        assertEquals(new DecimalType(200), ids.get(ids.size() - 1));
    }

    @Test
    void aStopAfterAvailableStillReachesAThingEditedDuringTheCharge() {
        AtomicReference<@Nullable Integer> stored = new AtomicReference<>(100);
        when(server.transactionConnector(100, "charger"))
                .thenAnswer(invocation -> stored.get() != null ? Integer.valueOf(1) : null);
        when(server.openTransactionFor("charger", 1)).thenAnswer(invocation -> stored.get());
        doAnswer(invocation -> {
            stored.set(null);
            return null;
        }).when(server).forgetTransaction(100);
        ThingHandlerCallback connectorCallback = mock(ThingHandlerCallback.class);
        OcppConnectorHandler connector = realConnector(1, connectorCallback);
        handler.onStartTransaction(start(1), 100);
        connector.thingUpdated(connector.getThing());
        connector.onStatusNotification(new eu.chargetime.ocpp.model.core.StatusNotificationRequest(1,
                eu.chargetime.ocpp.model.core.ChargePointErrorCode.NoError,
                eu.chargetime.ocpp.model.core.ChargePointStatus.Available), connector.outlet());

        handler.onStopTransaction(stop(100));

        verify(connectorCallback).stateUpdated(argThat(channel -> CHANNEL_TIMESTAMP_STOP.equals(channel.getId())),
                argThat(state -> !UnDefType.UNDEF.equals(state)));
    }

    @Test
    void aStoppedTransactionIsReleasedBeforeItsConnectorIsTold() {
        OcppConnectorHandler connector = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, connector);
        handler.onStartTransaction(start(1), 100);

        handler.onStopTransaction(stop(100));

        InOrder order = inOrder(server, connector);
        order.verify(server).forgetTransaction(100);
        order.verify(connector).onTransactionStopped(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void aConnectorRegisteredWhileItsTransactionIsReleasedIsToldOfTheStop() {
        AtomicReference<@Nullable Integer> stored = new AtomicReference<>(100);
        when(server.transactionConnector(100, "charger")).thenReturn(1);
        when(server.openTransactionFor("charger", 1)).thenAnswer(invocation -> stored.get());
        ThingHandlerCallback connectorCallback = mock(ThingHandlerCallback.class);
        doAnswer(invocation -> {
            realConnector(1, connectorCallback);
            stored.set(null);
            return null;
        }).when(server).forgetTransaction(100);

        handler.onStopTransaction(stop(100));

        assertEquals(List.of(new DecimalType(100), UnDefType.UNDEF), transactionIds(connectorCallback));
    }

    @Test
    void aStopReachesTheHandlerThatReplacedTheOneItsTransactionStartedOn() {
        OcppConnectorHandler first = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, first);
        handler.onStartTransaction(start(1), 100);
        handler.unregisterConnector(1, first);
        OcppConnectorHandler second = mock(OcppConnectorHandler.class);
        handler.registerConnector(1, second);
        when(server.transactionConnector(100, "charger")).thenReturn(1);

        handler.onStopTransaction(stop(100));

        verify(second).onTransactionStopped(any(), org.mockito.ArgumentMatchers.anyInt());
        verify(first, never()).onTransactionStopped(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @Timeout(10)
    void aStopArrivingWhileAConnectorRecoversItsTransactionStillEndsIt() throws InterruptedException {
        when(server.transactionConnector(100, "charger")).thenReturn(1);
        Thread stopping = new Thread(() -> handler.onStopTransaction(stop(100)));
        when(server.openTransactionFor("charger", 1)).thenAnswer(invocation -> {
            stopping.start();
            while (stopping.isAlive() && stopping.getState() != Thread.State.BLOCKED) {
                Thread.sleep(5);
            }
            return 100;
        });
        ThingHandlerCallback connectorCallback = mock(ThingHandlerCallback.class);

        realConnector(1, connectorCallback);
        stopping.join(5000);

        assertEquals(List.of(new DecimalType(100), UnDefType.UNDEF), transactionIds(connectorCallback));
    }

    private static List<State> transactionIds(ThingHandlerCallback callback) {
        ArgumentCaptor<State> states = ArgumentCaptor.forClass(State.class);
        verify(callback, atLeastOnce()).stateUpdated(argThat(channel -> CHANNEL_TRANSACTION_ID.equals(channel.getId())),
                states.capture());
        return states.getAllValues();
    }

    @Test
    void aStopForAnotherChargersTransactionDoesNotClearItFromTheStore() {
        when(server.transactionConnector(500, "charger")).thenReturn(null);

        handler.onStopTransaction(stop(500));

        verify(server, org.mockito.Mockito.never()).forgetTransaction(500);
    }

    @Test
    void theChargePointAsksTheServerForTheMeterStartOfItsOwnTransaction() {
        when(server.meterStartOf(55, "charger")).thenReturn(1000);

        assertEquals(Integer.valueOf(1000), handler.recoverMeterStart(55));
    }

    @Test
    void aConnectorRecoversItsOpenTransactionIdFromTheServer() {
        when(server.openTransactionFor("charger", 1)).thenReturn(55);

        assertEquals(Integer.valueOf(55), handler.recoverTransactionId(1));
    }

    @Test
    void anAvailableStatusWithoutAStopClearsThePersistedTransaction() {
        // Available means no active transaction, so a lost StopTransaction must not leave a persisted one.
        when(server.openTransactionFor("charger", 1)).thenReturn(55);
        OcppConnectorHandler connector = realConnector(1);

        connector.onStatusNotification(new eu.chargetime.ocpp.model.core.StatusNotificationRequest(1,
                eu.chargetime.ocpp.model.core.ChargePointErrorCode.NoError,
                eu.chargetime.ocpp.model.core.ChargePointStatus.Available), connector.outlet());

        verify(server).forgetTransaction(55);
    }

    private OcppConnectorHandler realConnector(int connectorId) {
        return realConnector(connectorId, mock(ThingHandlerCallback.class));
    }

    private OcppConnectorHandler realConnector(int connectorId, ThingHandlerCallback connCallback) {
        Bridge cpBridge = mock(Bridge.class);
        when(cpBridge.getHandler()).thenReturn(handler);

        org.openhab.core.thing.Thing connThing = mock(org.openhab.core.thing.Thing.class);
        ThingUID connUid = new ThingUID(org.openhab.binding.ocpp.internal.OcppBindingConstants.THING_TYPE_CONNECTOR,
                "server", "charger", "c" + connectorId);
        when(connThing.getUID()).thenReturn(connUid);
        when(connThing.getThingTypeUID())
                .thenReturn(org.openhab.binding.ocpp.internal.OcppBindingConstants.THING_TYPE_CONNECTOR);
        when(connThing.getBridgeUID()).thenReturn(CP_UID);
        when(connThing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", connectorId)));
        when(connThing.getChannels()).thenReturn(java.util.List.of());
        when(connThing.getProperties()).thenReturn(Map.of());

        when(connCallback.getBridge(CP_UID)).thenReturn(cpBridge);

        OcppConnectorHandler connector = new OcppConnectorHandler(connThing);
        connector.setCallback(connCallback);
        connector.initialize();
        return connector;
    }
}
