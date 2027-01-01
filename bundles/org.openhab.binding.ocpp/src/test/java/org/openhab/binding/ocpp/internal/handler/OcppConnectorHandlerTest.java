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
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ocpp.internal.transport.ChargerCapabilities;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import eu.chargetime.ocpp.model.Confirmation;
import eu.chargetime.ocpp.model.Request;
import eu.chargetime.ocpp.model.core.AvailabilityStatus;
import eu.chargetime.ocpp.model.core.ChangeAvailabilityConfirmation;
import eu.chargetime.ocpp.model.core.ChargePointErrorCode;
import eu.chargetime.ocpp.model.core.ChargePointStatus;
import eu.chargetime.ocpp.model.core.ChargingProfilePurposeType;
import eu.chargetime.ocpp.model.core.MeterValuesRequest;
import eu.chargetime.ocpp.model.core.RemoteStopTransactionRequest;
import eu.chargetime.ocpp.model.core.StatusNotificationRequest;
import eu.chargetime.ocpp.model.core.StopTransactionRequest;
import eu.chargetime.ocpp.model.smartcharging.ChargingProfileStatus;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileConfirmation;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileRequest;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileStatus;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileConfirmation;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileRequest;

/**
 * Tests how {@link OcppConnectorHandler} turns a charger's reported status into channel state.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null" })
class OcppConnectorHandlerTest {

    private static final ThingUID THING_UID = new ThingUID(THING_TYPE_CONNECTOR, "server", "charger", "c1");

    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) OcppConnectorHandler handler;

    private @NonNullByDefault({}) Thing thing;

    @BeforeEach
    void setUp() {
        thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(THING_UID);
        when(thing.getThingTypeUID()).thenReturn(THING_TYPE_CONNECTOR);
        when(thing.getChannels()).thenReturn(java.util.List.of());
        when(thing.getConfiguration()).thenReturn(new org.openhab.core.config.core.Configuration());
        when(thing.getProperties()).thenReturn(java.util.Map.of());
        callback = mock(ThingHandlerCallback.class);
        handler = new OcppConnectorHandler(thing);
        handler.setCallback(callback);
    }

    private static StatusNotificationRequest status(ChargePointStatus status) {
        return new StatusNotificationRequest(1, ChargePointErrorCode.NoError, status);
    }

    private void assertChannel(String channelId, org.openhab.core.types.State expected) {
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, channelId)), eq(expected));
    }

    @Test
    void chargingReportsAnActiveSessionWithACablePresent() {
        handler.onStatusNotification(status(ChargePointStatus.Charging), handler.outlet());

        assertChannel(CHANNEL_STATUS, new StringType("Charging"));
        assertChannel(CHANNEL_CHARGING, OnOffType.ON);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
    }

    @Test
    void aSuspendedSessionIsStillAnActiveSession() {
        handler.onStatusNotification(status(ChargePointStatus.SuspendedEV), handler.outlet());

        assertChannel(CHANNEL_CHARGING, OnOffType.ON);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
    }

    @Test
    void availableClearsChargingEvenIfATransactionWasNeverStopped() {
        handler.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 0,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7, handler.outlet());

        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        assertChannel(CHANNEL_CHARGING, OnOffType.OFF);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.OFF);
    }

    @Test
    void aRecoveredTransactionSizesItsSessionFromTheStoredMeterStart() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        when(chargePoint.recoverMeterStart(7)).thenReturn(1000);
        when(chargePoint.recoverExternalStart(7)).thenReturn(null);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        handler.initialize();
        assertChannel(CHANNEL_METER_START,
                new org.openhab.core.library.types.QuantityType<>(1000, org.openhab.core.library.unit.Units.WATT_HOUR));

        handler.onTransactionStopped(new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7), handler.outlet());

        assertChannel(CHANNEL_SESSION_ENERGY,
                new org.openhab.core.library.types.QuantityType<>(600, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void aStopDuringRecoveryIsNotUndoneByIt() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        when(chargePoint.recoverMeterStart(7)).thenAnswer(invocation -> {
            handler.onTransactionStopped(new StopTransactionRequest(1600, ZonedDateTime.now(ZoneOffset.UTC), 7),
                    handler.outlet());
            return 1000;
        });
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        handler.initialize();

        clearInvocations(callback);
        handler.handleCommand(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID), RefreshType.REFRESH);

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
    }

    @Test
    void aLimitSentWhileDisposingIsNoDefaultProfile() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        startTransaction(7);
        doAnswer(invocation -> {
            command(CHANNEL_CHARGE_LIMIT, new QuantityType<>(10, Units.AMPERE));
            return null;
        }).when(chargePoint).unregisterConnector(1, handler);
        clearInvocations(chargePoint);

        handler.dispose();

        verify(chargePoint, never()).send(argThat(
                request -> request instanceof SetChargingProfileRequest profile && profile.getCsChargingProfiles()
                        .getChargingProfilePurpose() == ChargingProfilePurposeType.TxDefaultProfile));
    }

    @Test
    void sessionEnergyIsPublishedAtStopAsMeterStopMinusMeterStart() {
        handler.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7, handler.outlet());
        handler.onTransactionStopped(new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7), handler.outlet());

        assertChannel(CHANNEL_SESSION_ENERGY,
                new org.openhab.core.library.types.QuantityType<>(1500, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void theSessionTotalSettlesBeforeTheTransactionIsCleared() {
        handler.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7, handler.outlet());
        handler.onTransactionStopped(new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7), handler.outlet());

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(callback);
        inOrder.verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_SESSION_ENERGY)),
                eq(new org.openhab.core.library.types.QuantityType<>(1500,
                        org.openhab.core.library.unit.Units.WATT_HOUR)));
        inOrder.verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TIMESTAMP_STOP)), any());
        inOrder.verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID)),
                eq(UnDefType.UNDEF));
    }

    @Test
    void aStopWithoutAKnownMeterStartPublishesNoSessionTotal() {
        handler.onTransactionStopped(new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7), handler.outlet());

        assertChannel(CHANNEL_SESSION_ENERGY, UnDefType.UNDEF);
    }

    @Test
    void aRemoteStartTheChargerDoesNotAnswerIsRetried() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        when(thing.getConfiguration()).thenReturn(new org.openhab.core.config.core.Configuration(
                java.util.Map.of("remoteStartRetries", new java.math.BigDecimal(1))));
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.isReady()).thenReturn(true);
        when(chargePoint.getCapabilities()).thenReturn(ChargerCapabilities.unknown());
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(org.mockito.ArgumentMatchers.anyInt())).thenReturn(null);
        when(chargePoint.send(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(eu.chargetime.ocpp.model.Confirmation.class)));
        when(chargePoint.send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest)))
                .thenReturn(CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("no answer")));
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);

        handler.initialize();
        command(CHANNEL_CHARGING, OnOffType.ON);

        verify(chargePoint, timeout(10000).times(2))
                .send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest));
    }

    @Test
    void aStartStillWaitingForItsAnswerIsNotRetriedAfterOff() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        when(thing.getConfiguration()).thenReturn(new org.openhab.core.config.core.Configuration(
                java.util.Map.of("remoteStartRetries", new java.math.BigDecimal(1))));
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.isReady()).thenReturn(true);
        when(chargePoint.getCapabilities()).thenReturn(ChargerCapabilities.unknown());
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(org.mockito.ArgumentMatchers.anyInt())).thenReturn(null);
        when(chargePoint.send(any()))
                .thenReturn(CompletableFuture.completedFuture(mock(eu.chargetime.ocpp.model.Confirmation.class)));
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> unanswered = new CompletableFuture<>();
        when(chargePoint.send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest)))
                .thenReturn(unanswered);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        handler.initialize();

        command(CHANNEL_CHARGING, OnOffType.ON);
        verify(chargePoint, timeout(2000))
                .send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest));
        command(CHANNEL_CHARGING, OnOffType.OFF);
        unanswered.completeExceptionally(new java.util.concurrent.TimeoutException("no answer"));

        verify(chargePoint, org.mockito.Mockito.after(6500).times(1))
                .send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.RemoteStartTransactionRequest));
    }

    @Test
    void preparingMeansACableIsPluggedInButNotYetCharging() {
        handler.onStatusNotification(status(ChargePointStatus.Preparing), handler.outlet());

        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
        assertChannel(CHANNEL_CHARGING, OnOffType.OFF);
    }

    @Test
    void unavailableIsReportedAsNotAvailable() {
        handler.onStatusNotification(status(ChargePointStatus.Unavailable), handler.outlet());

        assertChannel(CHANNEL_AVAILABILITY, OnOffType.OFF);
    }

    @Test
    void anOperationalStatusIsReportedAsAvailable() {
        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        assertChannel(CHANNEL_AVAILABILITY, OnOffType.ON);
    }

    private static eu.chargetime.ocpp.model.core.MeterValuesRequest meterValues(String measurand,
            @org.eclipse.jdt.annotation.Nullable String phase, String unit, String value) {
        eu.chargetime.ocpp.model.core.SampledValue sample = new eu.chargetime.ocpp.model.core.SampledValue(value);
        sample.setMeasurand(measurand);
        if (phase != null) {
            sample.setPhase(phase);
        }
        sample.setUnit(unit);
        eu.chargetime.ocpp.model.core.MeterValuesRequest request = new eu.chargetime.ocpp.model.core.MeterValuesRequest(
                1);
        request.setMeterValue(new eu.chargetime.ocpp.model.core.MeterValue[] {
                new eu.chargetime.ocpp.model.core.MeterValue(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC),
                        new eu.chargetime.ocpp.model.core.SampledValue[] { sample }) });
        return request;
    }

    @Test
    void aMeasurandTheChargerReportsGetsAChannelEvenIfItIsNotDeclared() {
        handler.onMeterValues(meterValues("SoC", null, "Percent", "62"), handler.outlet());

        org.mockito.ArgumentCaptor<Thing> updated = org.mockito.ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        org.junit.jupiter.api.Assertions.assertNotNull(
                updated.getValue().getChannel(new ChannelUID(THING_UID, CHANNEL_SOC)),
                "reporting SoC should have added the soc channel");
    }

    @Test
    void aDeclaredMeasurandDoesNotTriggerAThingUpdate() {
        handler.onMeterValues(meterValues("Current.Import", "L1", "A", "14.2"), handler.outlet());

        verify(callback, org.mockito.Mockito.never()).thingUpdated(org.mockito.ArgumentMatchers.any());
        assertChannel(CHANNEL_CURRENT_L1, new org.openhab.core.library.types.QuantityType<>("14.2 A"));
    }

    @Test
    void aMultiBlockMeterValuesPublishesTheLastBlocksTimestamp() {
        java.time.ZonedDateTime older = java.time.ZonedDateTime.parse("2026-01-01T10:00:00Z");
        java.time.ZonedDateTime newer = java.time.ZonedDateTime.parse("2026-01-01T10:05:00Z");
        eu.chargetime.ocpp.model.core.SampledValue first = new eu.chargetime.ocpp.model.core.SampledValue("10");
        first.setMeasurand("Energy.Active.Import.Register");
        first.setUnit("Wh");
        eu.chargetime.ocpp.model.core.SampledValue second = new eu.chargetime.ocpp.model.core.SampledValue("20");
        second.setMeasurand("Energy.Active.Import.Register");
        second.setUnit("Wh");
        eu.chargetime.ocpp.model.core.MeterValuesRequest request = new eu.chargetime.ocpp.model.core.MeterValuesRequest(
                1);
        request.setMeterValue(new eu.chargetime.ocpp.model.core.MeterValue[] {
                new eu.chargetime.ocpp.model.core.MeterValue(older,
                        new eu.chargetime.ocpp.model.core.SampledValue[] { first }),
                new eu.chargetime.ocpp.model.core.MeterValue(newer,
                        new eu.chargetime.ocpp.model.core.SampledValue[] { second }) });

        handler.onMeterValues(request, handler.outlet());

        assertChannel(CHANNEL_TIMESTAMP, new org.openhab.core.library.types.DateTimeType(newer));
    }

    @Test
    void aNewestFirstMeterValuesPublishesTheNewestReadingAndTimestamp() {
        java.time.ZonedDateTime older = java.time.ZonedDateTime.parse("2026-01-01T10:00:00Z");
        java.time.ZonedDateTime newer = java.time.ZonedDateTime.parse("2026-01-01T10:05:00Z");
        eu.chargetime.ocpp.model.core.SampledValue stale = new eu.chargetime.ocpp.model.core.SampledValue("10");
        stale.setMeasurand("Energy.Active.Import.Register");
        stale.setUnit("Wh");
        eu.chargetime.ocpp.model.core.SampledValue fresh = new eu.chargetime.ocpp.model.core.SampledValue("20");
        fresh.setMeasurand("Energy.Active.Import.Register");
        fresh.setUnit("Wh");
        eu.chargetime.ocpp.model.core.MeterValuesRequest request = new eu.chargetime.ocpp.model.core.MeterValuesRequest(
                1);
        request.setMeterValue(new eu.chargetime.ocpp.model.core.MeterValue[] {
                new eu.chargetime.ocpp.model.core.MeterValue(newer,
                        new eu.chargetime.ocpp.model.core.SampledValue[] { fresh }),
                new eu.chargetime.ocpp.model.core.MeterValue(older,
                        new eu.chargetime.ocpp.model.core.SampledValue[] { stale }) });

        handler.onMeterValues(request, handler.outlet());

        assertChannel(CHANNEL_TIMESTAMP, new org.openhab.core.library.types.DateTimeType(newer));
        assertChannel(CHANNEL_ENERGY_ACTIVE_IMPORT,
                new org.openhab.core.library.types.QuantityType<>(20, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void aFaultLeavesAvailabilityAlone() {
        // Faulted reports a fault, not the operator taking the connector out of service, so availability must
        // stand.
        handler.onStatusNotification(status(ChargePointStatus.Faulted), handler.outlet());

        verify(callback, org.mockito.Mockito.never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_AVAILABILITY)),
                org.mockito.ArgumentMatchers.any());
    }

    /** Attaches via the ONLINE bridge path so set-up sends nothing. */
    private OcppChargePointHandler attachReadyChargePoint() {
        return attachReadyChargePoint(ClearChargingProfileStatus.Accepted);
    }

    private OcppChargePointHandler attachReadyChargePoint(ClearChargingProfileStatus clearStatus) {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.isReady()).thenReturn(true);
        when(chargePoint.getCapabilities()).thenReturn(ChargerCapabilities.unknown());
        when(chargePoint.send(any())).thenAnswer(invocation -> {
            Request request = invocation.getArgument(0);
            if (request instanceof ClearChargingProfileRequest) {
                return CompletableFuture.completedFuture(new ClearChargingProfileConfirmation(clearStatus));
            }
            return CompletableFuture
                    .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        });
        Bridge chargePointBridge = mock(Bridge.class);
        when(chargePointBridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(chargePointBridge);
        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        return chargePoint;
    }

    private void command(String channelId, Command value) {
        handler.handleCommand(new ChannelUID(THING_UID, channelId), value);
    }

    @Test
    void aLimitSetDuringATransactionBecomesTheDefaultOnceItEnds() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        endTransaction(7);

        SetChargingProfileRequest carried = lastProfile(chargePoint);
        assertEquals(ChargingProfilePurposeType.TxDefaultProfile,
                carried.getCsChargingProfiles().getChargingProfilePurpose());
        assertEquals(10.0, sentLimit(carried));
    }

    @Test
    void aPauseDuringATransactionStillHoldsForTheNextOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        startTransaction(7);
        command(CHANNEL_PAUSE, OnOffType.ON);
        clearInvocations(chargePoint);

        endTransaction(7);

        SetChargingProfileRequest carried = lastProfile(chargePoint);
        assertEquals(ChargingProfilePurposeType.TxDefaultProfile,
                carried.getCsChargingProfiles().getChargingProfilePurpose());
        assertEquals(0.0, sentLimit(carried));
    }

    @Test
    void aSessionThatEndsWithoutAStopStillPassesItsLimitOn() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        assertEquals(ChargingProfilePurposeType.TxDefaultProfile,
                lastProfile(chargePoint).getCsChargingProfiles().getChargingProfilePurpose());
    }

    @Test
    void aTransactionNobodyThrottledEndsWithoutTouchingTheProfile() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        startTransaction(7);

        endTransaction(7);

        verify(chargePoint, never())
                .send(argThat(r -> r instanceof SetChargingProfileRequest || r instanceof ClearChargingProfileRequest));
    }

    @Test
    void aConnectorThatAlwaysUsesTheDefaultIsNotSentItAgain() {
        when(thing.getConfiguration()).thenReturn(
                new org.openhab.core.config.core.Configuration(java.util.Map.of("forceTxDefaultProfile", true)));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        endTransaction(7);

        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    private void rememberStop() {
        when(thing.getProperties()).thenReturn(Map.of(PROPERTY_PERSISTED_STOP, "true"));
    }

    private static boolean isClear(Request request) {
        return request instanceof ClearChargingProfileRequest;
    }

    /**
     * The bug this guards. A session that ends stopped leaves 0 A in the charger's persistent default profile,
     * which outlives the runtime that wrote it: openHAB restarts knowing no limit, the stop stands, and every
     * charge after it is suspended with nothing on screen to say why. A rule that only writes on change never
     * lifts it.
     */
    @Test
    void aStopLeftByAnEarlierRunIsReleased() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        handler.onChargePointReady();

        verify(chargePoint).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    @Test
    void aReleasedStopShowsTheConnectorAsNoLongerPaused() {
        rememberStop();
        attachReadyChargePoint();

        handler.onChargePointReady();

        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_PAUSE)), eq(OnOffType.OFF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
    }

    /**
     * The other half, and the reason this reads the remembered value instead of clearing on principle: a cap is
     * somebody's fuse. Dropping it on every restart would trade a charge that never starts for one that draws
     * more than the wiring allows.
     */
    @Test
    void aCapLeftByAnEarlierRunIsLeftExactlyWhereItIs() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        handler.onChargePointReady();

        verify(chargePoint, never()).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    /** This run's own pause is live intent, not residue, so releasing it would start a car somebody stopped. */
    @Test
    void aPauseThisRunSetIsNotMistakenForResidue() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        command(CHANNEL_PAUSE, OnOffType.ON);
        clearInvocations(chargePoint);

        handler.onChargePointReady();

        verify(chargePoint, never()).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    /** The wallboxes reconnect all day; only the first readiness of a run has anything to account for. */
    @Test
    void aStopIsReleasedOnceNotOnEveryReconnect() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        handler.onChargePointReady();
        handler.onChargePointReady();

        verify(chargePoint, times(1)).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    /** A restart mid-session must not lift the transaction's own cap along with the old stop. */
    @Test
    void releasingAStopLeavesTheTransactionsOwnCap() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        handler.onChargePointReady();

        verify(chargePoint).send(argThat(r -> r instanceof ClearChargingProfileRequest clear
                && clear.getChargingProfilePurpose() == ChargingProfilePurposeType.TxDefaultProfile));
    }

    @Test
    void aConnectorAddedToAConnectedChargerReleasesTheStop() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);

        handler.initialize();

        verify(chargePoint).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    /**
     * Joins the two halves: the release above can only work if the run that persisted the stop wrote it down.
     * A pause carried past its transaction is exactly how a charger ends up holding one.
     */
    @Test
    void aPauseCarriedPastATransactionIsWrittenDown() {
        attachReadyChargePoint();
        startTransaction(7);
        command(CHANNEL_PAUSE, OnOffType.ON);

        endTransaction(7);

        verify(thing).setProperty(eq(PROPERTY_PERSISTED_STOP), endsWith("#1"));
    }

    /** Carrying a cap past a transaction overwrites the stop on the charger, so the note goes with it. */
    @Test
    void aCapCarriedPastATransactionForgetsAnEarlierStop() {
        rememberStop();
        attachReadyChargePoint();
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        endTransaction(7);

        verify(thing).setProperty(PROPERTY_PERSISTED_STOP, null);
    }

    /**
     * The churn guard. A connector that always writes the default profile does so on every solar ramp step, and
     * a property update puts the Thing through the registry each time, so an unchanged state writes nothing.
     */
    @Test
    void aRampingCapWritesNoPropertyWhenNoStopIsRemembered() {
        attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(12));
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(14));

        verify(thing, never()).setProperty(eq(PROPERTY_PERSISTED_STOP), any());
    }

    @Test
    void aChargeEndingOnAnotherLimitStartsTheNextAtTheStartLimit() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));
        clearInvocations(chargePoint);

        endTransaction(7);

        SetChargingProfileRequest next = lastProfile(chargePoint);
        assertEquals(ChargingProfilePurposeType.TxDefaultProfile,
                next.getCsChargingProfiles().getChargingProfilePurpose());
        assertEquals(8.0, sentLimit(next));
    }

    @Test
    void aChargeEndingPausedStartsTheNextAtTheStartLimitUnpaused() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);
        startTransaction(7);
        command(CHANNEL_PAUSE, OnOffType.ON);
        clearInvocations(chargePoint, callback);

        endTransaction(7);

        assertEquals(8.0, sentLimit(lastProfile(chargePoint)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_PAUSE)), eq(OnOffType.OFF));
    }

    @Test
    void aChargeNobodyThrottledStillEndsAtTheStartLimit() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);
        startTransaction(7);
        clearInvocations(chargePoint);

        endTransaction(7);

        assertEquals(8.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void theStartLimitIsWhereAChargerStartsOutOnce() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);
        handler.onChargePointReady();
        handler.onChargePointReady();

        verify(chargePoint, times(1)).send(argThat(r -> r instanceof SetChargingProfileRequest));
        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest && sentLimit(r) == 8.0));
    }

    @Test
    void aConnectorAddedToAConnectedChargerStartsAtTheStartLimit() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);

        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest && sentLimit(r) == 8.0));
    }

    @Test
    void aLimitOfThisRunIsNotReplacedByTheStartLimit() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(8);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(12));
        clearInvocations(chargePoint);

        handler.onChargePointReady();

        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    private OcppChargePointHandler attachWithStartLimit(double amps) {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("startLimit", amps)));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        handler.initialize();
        return chargePoint;
    }

    @Test
    void aChargePointMaxConnectorSendsItsLimitToConnectorZeroDuringACharge() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        startTransaction(7);
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        SetChargingProfileRequest sent = lastProfile(chargePoint);
        assertEquals(0, sent.getConnectorId().intValue());
        assertEquals(ChargingProfilePurposeType.ChargePointMaxProfile,
                sent.getCsChargingProfiles().getChargingProfilePurpose());
        assertEquals(10.0, sentLimit(sent));
    }

    @Test
    void aChargePointMaxLimitIsNotSentAgainWhenTheChargeEnds() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        endTransaction(7);

        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    @Test
    void clearLimitRemovesTheChargePointMaxProfileFromConnectorZero() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);

        verify(chargePoint)
                .send(argThat(r -> r instanceof ClearChargingProfileRequest clear && clear.getConnectorId() == 0
                        && clear.getChargingProfilePurpose() == ChargingProfilePurposeType.ChargePointMaxProfile));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
    }

    @Test
    void aPauseIsNotSentAsAChargePointMaxProfileOfZero() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint, callback);

        command(CHANNEL_PAUSE, OnOffType.ON);

        verify(chargePoint, never())
                .send(argThat(r -> r instanceof SetChargingProfileRequest || r instanceof ClearChargingProfileRequest));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_PAUSE)), eq(OnOffType.OFF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)),
                eq(new QuantityType<>(10.0, Units.AMPERE)));

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        assertEquals(6.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void aZeroLimitIsNotSentAsAChargePointMaxProfile() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(0));
        command(CHANNEL_POWER_LIMIT, new DecimalType(0));

        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    @Test
    void aLimitThatRoundsToZeroIsNotSentAsAChargePointMaxProfile() {
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of());
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(0.04));

        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    @Test
    void aSecondChargePointMaxConnectorOnTheSameChargerSendsNothing() {
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("profilePurpose", PURPOSE_CHARGE_POINT_MAX, "connectorId", 2)));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.chargePointMaxOwner()).thenReturn(OptionalInt.of(1));
        handler.initialize();
        clearInvocations(chargePoint, callback);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);

        verify(chargePoint, never())
                .send(argThat(r -> r instanceof SetChargingProfileRequest || r instanceof ClearChargingProfileRequest));
        verify(callback, times(2)).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)),
                eq(UnDefType.UNDEF));
    }

    /** A cap on connector 0 does not overwrite a 0 A default an earlier run left on the connector itself. */
    @Test
    void aStopLeftByAnEarlierRunIsReleasedEvenWithAStartLimit() {
        rememberStop();
        OcppChargePointHandler chargePoint = attachChargePointMax(Map.of("startLimit", 8));

        verify(chargePoint)
                .send(argThat(r -> r instanceof ClearChargingProfileRequest clear && clear.getConnectorId() == 1
                        && clear.getChargingProfilePurpose() == ChargingProfilePurposeType.TxDefaultProfile));
        verify(chargePoint).send(argThat(
                r -> r instanceof SetChargingProfileRequest set && set.getConnectorId() == 0 && sentLimit(set) == 8.0));
    }

    @Test
    void switchingToChargePointMaxReleasesAStopTheEarlierModeLeft() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        handler.initialize();
        rememberStop();
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("profilePurpose", PURPOSE_CHARGE_POINT_MAX)));

        handler.thingUpdated(thing);

        verify(chargePoint).send(argThat(OcppConnectorHandlerTest::isClear));
    }

    @Test
    void aChargePointMaxLimitKeepsTheNoteOfAStopStillOnTheConnector() {
        rememberStop();
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("profilePurpose", PURPOSE_CHARGE_POINT_MAX)));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.send(argThat(OcppConnectorHandlerTest::isClear)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("offline")));
        handler.initialize();

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        verify(thing, never()).setProperty(PROPERTY_PERSISTED_STOP, null);
    }

    private OcppChargePointHandler attachChargePointMax(Map<String, Object> extra) {
        Map<String, Object> config = new HashMap<>(extra);
        config.put("profilePurpose", PURPOSE_CHARGE_POINT_MAX);
        when(thing.getConfiguration()).thenReturn(new Configuration(config));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        handler.initialize();
        return chargePoint;
    }

    private void linkExternalMeter() {
        when(callback.isChannelLinked(new ChannelUID(THING_UID, CHANNEL_EXTERNAL_ENERGY))).thenReturn(true);
    }

    private void externalReading(String reading) {
        command(CHANNEL_EXTERNAL_ENERGY, new QuantityType<>(reading));
    }

    private static QuantityType<?> wattHours(double wh) {
        return new QuantityType<>(wh, Units.WATT_HOUR);
    }

    @Test
    void externalReadingsConvertToWattHours() {
        assertEquals(1500.0, OcppConnectorHandler.toWattHours(new QuantityType<>("1.5 kWh")));
        assertEquals(2000.0, OcppConnectorHandler.toWattHours(new DecimalType(2)));
        assertEquals(null, OcppConnectorHandler.toWattHours(new QuantityType<>("7 kW")));
    }

    /** A CHARX has no meter of its own; the PowerTag on its supply is what the session is sized from. */
    @Test
    void aLinkedExternalMeterSizesTheSessionInsteadOfTheCharger() {
        attachReadyChargePoint();
        linkExternalMeter();
        externalReading("1000 kWh");
        startTransaction(7);
        externalReading("1005 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(5000));
    }

    @Test
    void theStartReadingIsKeptWithTheTransaction() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        linkExternalMeter();
        externalReading("1000 kWh");

        startTransaction(7);

        verify(chargePoint).rememberExternalStart(7, 1_000_000.0);
    }

    @Test
    void withoutAReadingAtTheStartTheChargerSizesTheSession() {
        attachReadyChargePoint();
        linkExternalMeter();
        startTransaction(7);
        externalReading("1005 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(1500));
    }

    @Test
    void anUnlinkedExternalChannelIsIgnored() {
        attachReadyChargePoint();
        externalReading("1000 kWh");
        startTransaction(7);
        externalReading("1005 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(1500));
    }

    @Test
    void aReadingFromBeforeTheMoveDoesNotStartTheSessionOfTheNewConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        linkExternalMeter();
        externalReading("1000 kWh");

        moveToConnector(2);
        startTransaction(7);
        externalReading("1005 kWh");
        endTransaction(7);

        verify(chargePoint, never()).rememberExternalStart(anyInt(), anyDouble());
        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(1500));
    }

    @Test
    void aReadingBeingTakenInWhileTheThingMovesDoesNotStartTheSessionOfTheNewConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        linkExternalMeter();
        QuantityType<?> reading = mock(QuantityType.class);
        doAnswer(invocation -> {
            moveToConnector(2);
            return wattHours(1_000_000);
        }).when(reading).toUnit(Units.WATT_HOUR);

        command(CHANNEL_EXTERNAL_ENERGY, reading);
        startTransaction(7);

        verify(chargePoint).registerConnector(2, handler);
        verify(chargePoint, never()).rememberExternalStart(anyInt(), anyDouble());
    }

    @Test
    void aCounterThatWentBackwardsGivesNoSessionTotal() {
        attachReadyChargePoint();
        linkExternalMeter();
        externalReading("1000 kWh");
        startTransaction(7);
        externalReading("3 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, UnDefType.UNDEF);
    }

    @Test
    void anExternalStartSurvivesARestart() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        when(chargePoint.recoverExternalStart(7)).thenReturn(1_000_000.0);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        linkExternalMeter();
        handler.initialize();
        externalReading("1002 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(2000));
    }

    /** The link was removed mid-session; a meterless charger's registers must not size it instead. */
    @Test
    void anExternalStartIsRecoveredWithoutTheLink() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
        sendUnlessWithdrawn(chargePoint);
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        when(chargePoint.recoverMeterStart(7)).thenReturn(0);
        when(chargePoint.recoverExternalStart(7)).thenReturn(1_000_000.0);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        handler.initialize();

        handler.onTransactionStopped(new StopTransactionRequest(0, ZonedDateTime.now(ZoneOffset.UTC), 7),
                handler.outlet());

        assertChannel(CHANNEL_SESSION_ENERGY, UnDefType.UNDEF);
    }

    @Test
    void aStopAfterAvailableIsSizedFromTheExternalMeter() {
        attachReadyChargePoint();
        linkExternalMeter();
        externalReading("1000 kWh");
        startTransaction(7);
        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());
        externalReading("1005 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(5000));
    }

    private void moveToConnector(int connectorId) {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", connectorId)));
        handler.thingUpdated(thing);
    }

    private void startTransaction(int transactionId) {
        handler.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), transactionId, handler.outlet());
    }

    private void endTransaction(int transactionId) {
        handler.onTransactionStopped(new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), transactionId), handler.outlet());
    }

    private static SetChargingProfileRequest lastProfile(OcppChargePointHandler chargePoint) {
        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, org.mockito.Mockito.atLeastOnce()).send(captor.capture());
        List<Request> sent = captor.getAllValues();
        return (SetChargingProfileRequest) sent.get(sent.size() - 1);
    }

    private static double sentLimit(Request request) {
        return ((SetChargingProfileRequest) request).getCsChargingProfiles().getChargingSchedule()
                .getChargingSchedulePeriod()[0].getLimit();
    }

    @Test
    void unpausingWithoutALimitClearsTheProfileInsteadOfSuspending() {
        // Un-pause with no stored limit must clear the cap, not re-send 0 A (0 A reads as suspend).
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        command(CHANNEL_PAUSE, OnOffType.ON);
        command(CHANNEL_PAUSE, OnOffType.OFF);

        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, times(2)).send(captor.capture());
        List<Request> requests = captor.getAllValues();

        assertTrue(requests.get(0) instanceof SetChargingProfileRequest, "pause must send a SetChargingProfile");
        assertEquals(0.0, sentLimit(requests.get(0)), "pause must cap the connector at 0 A");

        Request unpause = requests.get(1);
        assertTrue(unpause instanceof ClearChargingProfileRequest,
                "un-pausing without a limit must clear the profile, not re-send 0 A");
        ClearChargingProfileRequest clear = (ClearChargingProfileRequest) unpause;
        assertEquals(Integer.valueOf(1), clear.getConnectorId(), "clear must target this connector");
        assertEquals(Integer.valueOf(0), clear.getStackLevel(), "clear must target our stack level");
        verify(callback, org.mockito.Mockito.atLeastOnce())
                .stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)),
                eq(new org.openhab.core.library.types.QuantityType<>(0.0, org.openhab.core.library.unit.Units.AMPERE)));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_PAUSE)), eq(OnOffType.OFF));
    }

    @Test
    void aZeroChargeLimitStopsTheChargeRatherThanLiftingTheCap() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(0));

        assertEquals(0.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void aNegativeChargeLimitStopsTheChargeToo() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(-3));

        assertEquals(0.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void aZeroPowerLimitStopsTheCharge() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        command(CHANNEL_POWER_LIMIT, new DecimalType(0));

        assertEquals(0.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void clearLimitHandsTheCurrentBackToTheCharger() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);

        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, times(2)).send(captor.capture());
        assertTrue(captor.getAllValues().get(1) instanceof ClearChargingProfileRequest);
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CLEAR_LIMIT)), eq(OnOffType.OFF));
    }

    @Test
    void aLimitClearedDuringAPauseIsLiftedWhenThePauseEnds() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        command(CHANNEL_PAUSE, OnOffType.ON);

        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);
        verify(chargePoint, times(2)).send(any());
        command(CHANNEL_PAUSE, OnOffType.OFF);

        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, times(3)).send(captor.capture());
        assertTrue(captor.getAllValues().get(2) instanceof ClearChargingProfileRequest);
    }

    @Test
    void unpausingWithAZeroLimitKeepsTheChargeStopped() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(0));
        command(CHANNEL_PAUSE, OnOffType.ON);

        command(CHANNEL_PAUSE, OnOffType.OFF);

        assertEquals(0.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void aResumeIsPublishedEvenWhenTheChargerReportsNoProfileToClear() {
        // A charger with no matching profile answers ClearChargingProfile Unknown (not Accepted); still
        // uncapped.
        OcppChargePointHandler chargePoint = attachReadyChargePoint(ClearChargingProfileStatus.Unknown);

        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);

        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, times(1)).send(captor.capture());
        assertTrue(captor.getValue() instanceof ClearChargingProfileRequest, "clear-limit must clear the cap");
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_PAUSE)), eq(OnOffType.OFF));
    }

    @Test
    void unpausingRestoresAPreviouslySetLimit() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));
        command(CHANNEL_PAUSE, OnOffType.ON);
        command(CHANNEL_PAUSE, OnOffType.OFF);

        ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
        verify(chargePoint, times(3)).send(captor.capture());
        List<Request> requests = captor.getAllValues();

        assertEquals(16.0, sentLimit(requests.get(0)), "the explicit limit must be sent");
        assertEquals(0.0, sentLimit(requests.get(1)), "pause must cap at 0 A");
        Request unpause = requests.get(2);
        assertTrue(unpause instanceof SetChargingProfileRequest,
                "un-pausing with a set limit must restore it, not clear the cap");
        assertEquals(16.0, sentLimit(unpause), "un-pausing must restore the previous 16 A limit");
    }

    @Test
    void anAvailableForgetsAnOpenSessionWithoutLoggingATotalForIt() {
        startTransaction(7);
        handler.onMeterValues(meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"), handler.outlet());

        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_METER_STOP)), any());
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_SESSION_ENERGY)), any());
    }

    @Test
    void aStopThatArrivesAfterAvailableStillLogsTheSessionTotal() {
        startTransaction(7);
        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        endTransaction(7);

        assertChannel(CHANNEL_METER_STOP, new QuantityType<>(1600, Units.WATT_HOUR));
        assertChannel(CHANNEL_SESSION_ENERGY, new QuantityType<>(1500, Units.WATT_HOUR));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TIMESTAMP_STOP)), any());
    }

    @Test
    void aLateStopLeavesTheNextSessionRunning() {
        startTransaction(7);
        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());
        startTransaction(8);
        clearInvocations(callback);

        endTransaction(7);

        assertChannel(CHANNEL_METER_STOP, new QuantityType<>(1600, Units.WATT_HOUR));
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID)), any());
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_SESSION_ENERGY)), any());

        endTransaction(8);

        assertChannel(CHANNEL_SESSION_ENERGY, new QuantityType<>(1500, Units.WATT_HOUR));
        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
    }

    @Test
    void aRefreshPublishesTheTransactionTheConnectorHolds() {
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);

        startTransaction(7);
        clearInvocations(callback);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        assertChannel(CHANNEL_TRANSACTION_ID, new DecimalType(7));

        endTransaction(7);
        clearInvocations(callback);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
    }

    @Test
    void aRefreshAfterAvailableDoesNotReviveTheTransaction() {
        startTransaction(7);
        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());
        clearInvocations(callback);

        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
    }

    @Test
    void aRefreshOfAChannelWithoutAHeldValueStaysQuiet() {
        attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));
        handler.onStatusNotification(status(ChargePointStatus.Charging), handler.outlet());
        clearInvocations(callback);

        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);
        command(CHANNEL_PAUSE, RefreshType.REFRESH);
        command(CHANNEL_STATUS, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aRefreshAfterReinitialisingAnswersFromTheNewRun() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        handler.initialize();
        startTransaction(7);

        handler.dispose();
        handler.initialize();
        clearInvocations(callback);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);

        when(chargePoint.recoverTransactionId(1)).thenReturn(8);
        handler.dispose();
        handler.initialize();
        clearInvocations(callback);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        assertChannel(CHANNEL_TRANSACTION_ID, new DecimalType(8));
    }

    @Test
    void anEditedConnectorIdLeavesTheLimitAndPauseOfThePreviousConnectorBehind() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        command(CHANNEL_PAUSE, OnOffType.ON);
        clearInvocations(callback);
        moveToConnector(2);
        assertChannel(CHANNEL_PAUSE, OnOffType.OFF);
        assertChannel(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));

        verify(chargePoint)
                .send(argThat(r -> r instanceof SetChargingProfileRequest profile && profile.getConnectorId() == 2
                        && profile.getCsChargingProfiles().getChargingSchedule().getChargingSchedulePeriod()[0]
                                .getLimit() == 16.0));
    }

    /** A request goes out if it is still wanted when it is sent, as the queue of the charge point does it. */
    static void sendUnlessWithdrawn(OcppChargePointHandler chargePoint) {
        when(chargePoint.send(any(), any())).thenAnswer(invocation -> {
            BooleanSupplier wanted = invocation.getArgument(1);
            return wanted.getAsBoolean() ? chargePoint.send((Request) invocation.getArgument(0))
                    : CompletableFuture.failedFuture(new IllegalStateException("withdrawn"));
        });
    }

    private OcppChargePointHandler initializedOnConnector1() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        return chargePoint;
    }

    private Map<String, String> keepProperties() {
        Map<String, String> properties = new HashMap<>();
        when(thing.getProperties()).thenReturn(properties);
        when(thing.setProperty(any(), any())).thenAnswer(invocation -> {
            String value = invocation.getArgument(1);
            return value == null ? properties.remove(invocation.getArgument(0))
                    : properties.put(invocation.getArgument(0), value);
        });
        return properties;
    }

    @Test
    void aStopNotedByAnEarlierVersionStaysWithItsConnector() {
        Map<String, String> properties = keepProperties();
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        when(chargePoint.isReady()).thenReturn(false);
        handler.initialize();
        properties.put(PROPERTY_PERSISTED_STOP, "true");

        moveToConnector(2);
        when(chargePoint.isReady()).thenReturn(true);
        handler.onChargePointReady();

        verify(chargePoint, never()).send(argThat(OcppConnectorHandlerTest::isClear));
        assertTrue(properties.getOrDefault(PROPERTY_PERSISTED_STOP, "").endsWith("#1"));
    }

    @Test
    void aStopLeftOnThePreviousConnectorIsReleasedWhenTheThingComesBack() {
        Map<String, String> properties = keepProperties();
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        command(CHANNEL_PAUSE, OnOffType.ON);
        moveToConnector(2);
        verify(chargePoint, never()).send(argThat(OcppConnectorHandlerTest::isClear));

        moveToConnector(1);

        verify(chargePoint).send(argThat(request -> request instanceof ClearChargingProfileRequest clear
                && Integer.valueOf(1).equals(clear.getConnectorId())));
        assertFalse(properties.containsKey(PROPERTY_PERSISTED_STOP));
    }

    @Test
    void aStopIsReleasedOnTheWayBackAlsoWhenAFileEditDropsTheProperties() {
        Map<String, String> properties = keepProperties();
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        command(CHANNEL_PAUSE, OnOffType.ON);

        properties.clear();
        moveToConnector(2);
        properties.clear();
        moveToConnector(1);

        verify(chargePoint).send(argThat(request -> request instanceof ClearChargingProfileRequest clear
                && Integer.valueOf(1).equals(clear.getConnectorId())));
    }

    @Test
    void aStopAcceptedOnceTheThingIsBackIsReleased() {
        keepProperties();
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(argThat(SetChargingProfileRequest.class::isInstance))).thenReturn(late);
        command(CHANNEL_PAUSE, OnOffType.ON);
        moveToConnector(2);
        moveToConnector(1);
        verify(chargePoint, never()).send(argThat(OcppConnectorHandlerTest::isClear));

        late.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));

        verify(chargePoint).send(argThat(request -> request instanceof ClearChargingProfileRequest clear
                && Integer.valueOf(1).equals(clear.getConnectorId())));
    }

    @Test
    void aStopAcceptedAfterTheMoveIsNotedForThePreviousConnector() {
        Map<String, String> properties = keepProperties();
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(any())).thenReturn(late);
        command(CHANNEL_PAUSE, OnOffType.ON);
        moveToConnector(2);

        late.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));

        assertTrue(properties.getOrDefault(PROPERTY_PERSISTED_STOP, "").endsWith("#1"));
    }

    @Test
    void aLimitStillQueuedWhenTheThingMovesIsWithdrawn() {
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        List<BooleanSupplier> queued = new ArrayList<>();
        doAnswer(invocation -> {
            queued.add(invocation.getArgument(1));
            return new CompletableFuture<>();
        }).when(chargePoint).send(any(), any());
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        assertTrue(queued.get(0).getAsBoolean());

        moveToConnector(2);

        assertFalse(queued.get(0).getAsBoolean());
    }

    @ParameterizedTest
    @ValueSource(strings = { CHANNEL_AVAILABILITY, CHANNEL_UNLOCK, CHANNEL_CHARGING, CHANNEL_HARDWARE_MAX_CURRENT })
    void aCommandGivenForThePreviousConnectorIsNotSentToTheNewOne(String channel) {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("hardwareMaxCurrentKey", "MaxCurrent")));
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        AtomicBoolean moved = new AtomicBoolean();
        when(chargePoint.isReady()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                when(thing.getConfiguration())
                        .thenReturn(new Configuration(Map.of("connectorId", 2, "hardwareMaxCurrentKey", "MaxCurrent")));
                handler.thingUpdated(thing);
                clearInvocations(chargePoint);
            }
            return true;
        });

        command(channel, CHANNEL_HARDWARE_MAX_CURRENT.equals(channel) ? new DecimalType(16) : OnOffType.ON);

        assertTrue(moved.get());
        verify(chargePoint, never()).send(any());
    }

    @Test
    void whatThePreviousConnectorReportedIsNotShownOnTheNewOne() {
        initializedOnConnector1();
        int previous = handler.outlet();
        moveToConnector(2);
        clearInvocations(callback);

        handler.onStatusNotification(status(ChargePointStatus.Charging), previous);
        handler.onMeterValues(meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"), previous);

        verify(callback, never()).stateUpdated(any(), any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    void aMoveWaitsForTheStatusBeingShown() throws InterruptedException {
        initializedOnConnector1();
        when(thing.getBridgeUID()).thenReturn(new ThingUID(THING_TYPE_CHARGEPOINT, "server", "other"));
        // Not thingUpdated(), which waits for the handler anyway while a state is being updated.
        Thread move = new Thread(handler::initialize);
        AtomicReference<@Nullable String> waitsFor = new AtomicReference<>();
        doAnswer(invocation -> {
            move.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!blockedOn(move, Thread.currentThread()) && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(move.threadId());
            waitsFor.set(info == null || info.getLockInfo() == null ? null : info.getLockInfo().getClassName());
            return null;
        }).when(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_STATUS)), any());

        handler.onStatusNotification(status(ChargePointStatus.Charging), handler.outlet());
        move.join(TimeUnit.SECONDS.toMillis(5));

        assertEquals(Object.class.getName(), waitsFor.get());
    }

    @Test
    void aReadingBeingConvertedWhileTheThingMovesIsNotShownOnTheNewConnector() {
        initializedOnConnector1();
        MeterValuesRequest reading = meterValues("Energy.Active.Import.Register", null, "kWh", "1.6");
        AtomicBoolean moved = new AtomicBoolean();
        MeterValuesRequest slow = mock(MeterValuesRequest.class);
        when(slow.getMeterValue()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                moveToConnector(2);
                clearInvocations(callback);
            }
            return reading.getMeterValue();
        });

        handler.onMeterValues(slow, handler.outlet());

        assertTrue(moved.get());
        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aStartHandledWhileTheThingWasDisposedIsNotKeptOnTheNewConnector() {
        OcppChargePointHandler chargePoint = initializedOnConnector1();
        AtomicBoolean started = new AtomicBoolean();
        when(thing.getConfiguration()).thenAnswer(invocation -> {
            // Read between dispose() and initialize().
            if (started.compareAndSet(false, true)) {
                startTransaction(7);
            }
            return new Configuration(Map.of("connectorId", 2));
        });

        handler.thingUpdated(thing);
        command(CHANNEL_CHARGING, OnOffType.OFF);

        assertTrue(started.get());
        verify(chargePoint).registerConnector(2, handler);
        verify(chargePoint, never()).send(argThat(RemoteStopTransactionRequest.class::isInstance));
    }

    @Test
    void theSessionOfThePreviousConnectorIsNotShownOnTheNewOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        startTransaction(7);
        clearInvocations(callback);

        moveToConnector(2);

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
        assertChannel(CHANNEL_METER_START, UnDefType.UNDEF);
    }

    @Test
    void anAnswerForThePreviousConnectorIsNotShownOnTheNewOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(any())).thenReturn(late);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        moveToConnector(2);
        clearInvocations(callback);

        late.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));

        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), any());
    }

    @Test
    void aClearThatFailsAfterTheMoveIsNotSentToTheNewConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(any())).thenReturn(late);
        command(CHANNEL_CLEAR_LIMIT, OnOffType.ON);
        moveToConnector(2);
        clearInvocations(chargePoint);

        late.completeExceptionally(new IllegalStateException("Charger charger disconnected"));
        handler.onChargePointReady();

        verify(chargePoint, never()).send(any());
    }

    @Test
    void aRetryLeftFromThePreviousConnectorDoesNotSwallowTheLimitOfTheNewOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        handler.profileRetryMillis = 200;
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(any())).thenReturn(late);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        ThingUID bridgeUID = thing.getBridgeUID();
        // The answer fails halfway through the edit, so its retry is scheduled after dispose() cancelled them.
        when(thing.getBridgeUID()).thenAnswer(invocation -> {
            late.completeExceptionally(new IllegalStateException("Charger charger disconnected"));
            return bridgeUID;
        });
        moveToConnector(2);
        when(chargePoint.send(any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Charger charger disconnected")));

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));

        verify(chargePoint, timeout(5000).atLeast(2))
                .send(argThat(request -> request instanceof SetChargingProfileRequest profile
                        && profile.getConnectorId() == 2 && sentLimit(profile) == 16.0));
    }

    @Test
    void aFlushLeftFromThePreviousConnectorDoesNotHoldBackTheLimitOfTheNewOne() throws InterruptedException {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("connectorId", 1, "profileMinIntervalMs", 1500)));
        handler.thingUpdated(thing);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        CountDownLatch foundReady = new CountDownLatch(1);
        CountDownLatch disposed = new CountDownLatch(1);
        Thread previous = new Thread(() -> command(CHANNEL_CHARGE_LIMIT, new DecimalType(10)));
        when(chargePoint.isReady()).thenAnswer(invocation -> {
            if (previous.equals(Thread.currentThread())) {
                foundReady.countDown();
                disposed.await(5, TimeUnit.SECONDS);
            }
            return true;
        });
        previous.start();
        assertTrue(foundReady.await(5, TimeUnit.SECONDS));
        ThingUID bridgeUID = thing.getBridgeUID();
        // The command goes on halfway through the edit, so its flush is scheduled after dispose() cancelled them.
        when(thing.getBridgeUID()).thenAnswer(invocation -> {
            disposed.countDown();
            previous.join(5000);
            return bridgeUID;
        });
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("connectorId", 2, "profileMinIntervalMs", 1500)));
        handler.thingUpdated(thing);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));

        verify(chargePoint, timeout(5000)).send(argThat(request -> request instanceof SetChargingProfileRequest profile
                && profile.getConnectorId() == 2 && sentLimit(profile) == 16.0));
    }

    /** Moves the Thing and gives the new connector a limit while the previous transaction is being closed. */
    private void moveWhileTheTransactionCloses(OcppChargePointHandler chargePoint) {
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        startTransaction(7);
        AtomicBoolean moved = new AtomicBoolean();
        doAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 2, "startLimit", 6)));
                handler.thingUpdated(thing);
                command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));
            }
            return null;
        }).when(callback).stateUpdated(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID), UnDefType.UNDEF);
    }

    @Test
    void aStopHandledWhileTheThingMovesLeavesTheLimitOfTheNewConnector() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(6);
        moveWhileTheTransactionCloses(chargePoint);

        endTransaction(7);

        assertEquals(2, lastProfile(chargePoint).getConnectorId());
        assertEquals(16.0, sentLimit(lastProfile(chargePoint)));
    }

    @Test
    void anAvailableHandledWhileTheThingMovesLeavesTheLimitOfTheNewConnector() {
        OcppChargePointHandler chargePoint = attachWithStartLimit(6);
        moveWhileTheTransactionCloses(chargePoint);

        handler.onStatusNotification(status(ChargePointStatus.Available), handler.outlet());

        assertEquals(2, lastProfile(chargePoint).getConnectorId());
        assertEquals(16.0, sentLimit(lastProfile(chargePoint)));
    }

    /** Runs in between claiming a limit and sending it: the third look a limit takes at the capabilities. */
    private void betweenClaimAndSend(OcppChargePointHandler chargePoint, Runnable action) {
        AtomicInteger looks = new AtomicInteger();
        when(chargePoint.getCapabilities()).thenAnswer(invocation -> {
            if (looks.incrementAndGet() == 3) {
                action.run();
            }
            return ChargerCapabilities.unknown();
        });
    }

    @Test
    void aLimitClaimedBeforeTheMoveIsSentToNeitherConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        betweenClaimAndSend(chargePoint, () -> moveToConnector(2));

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));

        verify(chargePoint).registerConnector(2, handler);
        verify(chargePoint, never()).send(argThat(SetChargingProfileRequest.class::isInstance));
    }

    @Test
    void aLimitAboutToBeClaimedWhenTheThingMovesIsNotSent() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        clearInvocations(chargePoint);
        AtomicBoolean moved = new AtomicBoolean();
        when(chargePoint.isReady()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                moveToConnector(2);
            }
            return true;
        });

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));

        verify(chargePoint).registerConnector(2, handler);
        verify(chargePoint, never()).send(argThat(request -> request instanceof SetChargingProfileRequest
                || request instanceof ClearChargingProfileRequest));
    }

    @Test
    void aPauseGivenWhileTheThingMovesDoesNotHoldBackTheLimitsOfTheNewConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        AtomicBoolean moved = new AtomicBoolean();
        when(chargePoint.getCapabilities()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                moveToConnector(2);
            }
            return ChargerCapabilities.unknown();
        });

        command(CHANNEL_PAUSE, OnOffType.ON);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));

        verify(chargePoint).send(argThat(request -> request instanceof SetChargingProfileRequest profile
                && profile.getConnectorId() == 2 && sentLimit(profile) == 16.0));
    }

    @Test
    void anAvailabilityAnswerForThePreviousConnectorIsNotShownOnTheNewOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        CompletableFuture<Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(any())).thenReturn(late);
        command(CHANNEL_AVAILABILITY, OnOffType.OFF);
        moveToConnector(2);
        clearInvocations(callback);

        late.complete(new ChangeAvailabilityConfirmation(AvailabilityStatus.Accepted));

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aLimitClaimedInATransactionThatEndsBeforeItIsSentGoesOutAsTheDefault() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        startTransaction(7);
        betweenClaimAndSend(chargePoint, () -> endTransaction(7));

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));

        verify(chargePoint).send(argThat(SetChargingProfileRequest.class::isInstance));
        SetChargingProfileRequest carried = lastProfile(chargePoint);
        assertEquals(ChargingProfilePurposeType.TxDefaultProfile,
                carried.getCsChargingProfiles().getChargingProfilePurpose());
        assertEquals(6.0, sentLimit(carried));
    }

    @Test
    void aRememberedStopReleasedOnThePreviousConnectorDoesNotTouchTheNewOne() {
        keepProperties().put(PROPERTY_PERSISTED_STOP, "true");
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        CompletableFuture<Confirmation> release = new CompletableFuture<>();
        when(chargePoint.send(argThat(ClearChargingProfileRequest.class::isInstance))).thenReturn(release);
        handler.initialize();
        verify(chargePoint).send(argThat(ClearChargingProfileRequest.class::isInstance));
        moveToConnector(2);
        command(CHANNEL_PAUSE, OnOffType.ON);
        assertChannel(CHANNEL_PAUSE, OnOffType.ON);
        clearInvocations(callback, thing);

        release.complete(new ClearChargingProfileConfirmation(ClearChargingProfileStatus.Accepted));

        verify(callback, never()).stateUpdated(any(), any());
        verify(thing, never()).setProperty(any(), any());
    }

    @Test
    void theLimitOfThePreviousChargePointIsNotShownOnTheNewOne() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        Bridge other = mock(Bridge.class);
        when(other.getHandler()).thenReturn(chargePoint);
        ThingUID otherUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "other");
        when(callback.getBridge(otherUID)).thenReturn(other);
        when(thing.getBridgeUID()).thenReturn(otherUID);
        clearInvocations(callback);

        handler.thingUpdated(thing);

        assertChannel(CHANNEL_CHARGE_LIMIT, UnDefType.UNDEF);
    }

    @Test
    void anEditThatKeepsTheConnectorIdKeepsItsLimit() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(6));
        moveToConnector(1);
        clearInvocations(chargePoint);

        command(CHANNEL_PAUSE, OnOffType.OFF);

        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest profile
                && profile.getCsChargingProfiles().getChargingSchedule().getChargingSchedulePeriod()[0]
                        .getLimit() == 6.0));
    }

    @Test
    void aRefreshCannotRepublishATransactionAConcurrentStopEnded() throws Exception {
        CountDownLatch refreshPublishing = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        CountDownLatch stopFinished = new CountDownLatch(1);
        AtomicBoolean holdNextPublish = new AtomicBoolean();
        OcppConnectorHandler racing = new OcppConnectorHandler(thing) {
            @Override
            protected void updateState(ChannelUID channelUID, State state) {
                if (CHANNEL_TRANSACTION_ID.equals(channelUID.getId()) && holdNextPublish.getAndSet(false)) {
                    refreshPublishing.countDown();
                    try {
                        releaseRefresh.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                super.updateState(channelUID, state);
            }
        };
        racing.setCallback(callback);
        racing.onTransactionStarted(new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                ZonedDateTime.now(ZoneOffset.UTC)), 7, racing.outlet());
        List<State> published = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> published.add(invocation.getArgument(1))).when(callback)
                .stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID)), any());
        holdNextPublish.set(true);

        Thread refresh = new Thread(
                () -> racing.handleCommand(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID), RefreshType.REFRESH));
        Thread stop = new Thread(() -> {
            try {
                racing.onTransactionStopped(new StopTransactionRequest(1600, ZonedDateTime.now(ZoneOffset.UTC), 7),
                        racing.outlet());
            } finally {
                stopFinished.countDown();
            }
        });
        try {
            refresh.start();
            assertTrue(refreshPublishing.await(5, TimeUnit.SECONDS));
            stop.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!stopFinished.await(1, TimeUnit.MILLISECONDS) && !blockedOn(stop, refresh)) {
                assertTrue(System.nanoTime() < deadline, "the stop neither finished nor waited for the refresh");
            }
        } finally {
            releaseRefresh.countDown();
            refresh.join(5000);
            stop.join(5000);
        }

        assertEquals(List.of(new DecimalType(7), UnDefType.UNDEF), published);
    }

    private static boolean blockedOn(Thread waiter, Thread owner) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(waiter.threadId());
        return info != null && info.getThreadState() == Thread.State.BLOCKED
                && info.getLockOwnerId() == owner.threadId();
    }
}
