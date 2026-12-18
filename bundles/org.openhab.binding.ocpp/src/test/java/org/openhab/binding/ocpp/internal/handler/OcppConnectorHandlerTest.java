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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ocpp.internal.transport.ChargerCapabilities;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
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

import eu.chargetime.ocpp.model.Request;
import eu.chargetime.ocpp.model.core.ChargePointErrorCode;
import eu.chargetime.ocpp.model.core.ChargePointStatus;
import eu.chargetime.ocpp.model.core.ChargingProfilePurposeType;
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
        handler.onStatusNotification(1, status(ChargePointStatus.Charging));

        assertChannel(CHANNEL_STATUS, new StringType("Charging"));
        assertChannel(CHANNEL_CHARGING, OnOffType.ON);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
    }

    @Test
    void aSuspendedSessionIsStillAnActiveSession() {
        handler.onStatusNotification(1, status(ChargePointStatus.SuspendedEV));

        assertChannel(CHANNEL_CHARGING, OnOffType.ON);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
    }

    @Test
    void availableClearsChargingEvenIfATransactionWasNeverStopped() {
        handler.onTransactionStarted(1, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 0,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7);

        handler.onStatusNotification(1, status(ChargePointStatus.Available));

        assertChannel(CHANNEL_CHARGING, OnOffType.OFF);
        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.OFF);
    }

    @Test
    void aRecoveredTransactionSizesItsSessionFromTheStoredMeterStart() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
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

        handler.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7));

        assertChannel(CHANNEL_SESSION_ENERGY,
                new org.openhab.core.library.types.QuantityType<>(600, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void sessionEnergyIsPublishedAtStopAsMeterStopMinusMeterStart() {
        handler.onTransactionStarted(1, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7);
        handler.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7));

        assertChannel(CHANNEL_SESSION_ENERGY,
                new org.openhab.core.library.types.QuantityType<>(1500, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void theSessionTotalSettlesBeforeTheTransactionIsCleared() {
        handler.onTransactionStarted(1, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7);
        handler.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7));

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
        handler.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7));

        assertChannel(CHANNEL_SESSION_ENERGY, UnDefType.UNDEF);
    }

    @Test
    void aRemoteStartTheChargerDoesNotAnswerIsRetried() {
        ThingUID chargePointUID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
        when(thing.getBridgeUID()).thenReturn(chargePointUID);
        when(thing.getConfiguration()).thenReturn(new org.openhab.core.config.core.Configuration(
                java.util.Map.of("remoteStartRetries", new java.math.BigDecimal(1))));
        OcppChargePointHandler chargePoint = mock(OcppChargePointHandler.class);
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
        handler.onStatusNotification(1, status(ChargePointStatus.Preparing));

        assertChannel(CHANNEL_CABLE_CONNECTED, OnOffType.ON);
        assertChannel(CHANNEL_CHARGING, OnOffType.OFF);
    }

    @Test
    void unavailableIsReportedAsNotAvailable() {
        handler.onStatusNotification(1, status(ChargePointStatus.Unavailable));

        assertChannel(CHANNEL_AVAILABILITY, OnOffType.OFF);
    }

    @Test
    void anOperationalStatusIsReportedAsAvailable() {
        handler.onStatusNotification(1, status(ChargePointStatus.Available));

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
        handler.onMeterValues(1, meterValues("SoC", null, "Percent", "62"));

        org.mockito.ArgumentCaptor<Thing> updated = org.mockito.ArgumentCaptor.forClass(Thing.class);
        verify(callback).thingUpdated(updated.capture());
        org.junit.jupiter.api.Assertions.assertNotNull(
                updated.getValue().getChannel(new ChannelUID(THING_UID, CHANNEL_SOC)),
                "reporting SoC should have added the soc channel");
    }

    @Test
    void aDeclaredMeasurandDoesNotTriggerAThingUpdate() {
        handler.onMeterValues(1, meterValues("Current.Import", "L1", "A", "14.2"));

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

        handler.onMeterValues(1, request);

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

        handler.onMeterValues(1, request);

        assertChannel(CHANNEL_TIMESTAMP, new org.openhab.core.library.types.DateTimeType(newer));
        assertChannel(CHANNEL_ENERGY_ACTIVE_IMPORT,
                new org.openhab.core.library.types.QuantityType<>(20, org.openhab.core.library.unit.Units.WATT_HOUR));
    }

    @Test
    void aFaultLeavesAvailabilityAlone() {
        // Faulted reports a fault, not the operator taking the connector out of service, so availability must
        // stand.
        handler.onStatusNotification(1, status(ChargePointStatus.Faulted));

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

        handler.onStatusNotification(1, status(ChargePointStatus.Available));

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

        verify(thing).setProperty(PROPERTY_PERSISTED_STOP, "true");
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
        when(chargePoint.getChargePointId()).thenReturn("charger");
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        when(chargePoint.recoverMeterStart(7)).thenReturn(0);
        when(chargePoint.recoverExternalStart(7)).thenReturn(1_000_000.0);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getHandler()).thenReturn(chargePoint);
        when(callback.getBridge(chargePointUID)).thenReturn(bridge);
        handler.initialize();

        handler.onTransactionStopped(1, new StopTransactionRequest(0, ZonedDateTime.now(ZoneOffset.UTC), 7));

        assertChannel(CHANNEL_SESSION_ENERGY, UnDefType.UNDEF);
    }

    @Test
    void aStopAfterAvailableIsSizedFromTheExternalMeter() {
        attachReadyChargePoint();
        linkExternalMeter();
        externalReading("1000 kWh");
        startTransaction(7);
        handler.onStatusNotification(1, status(ChargePointStatus.Available));
        externalReading("1005 kWh");

        endTransaction(7);

        assertChannel(CHANNEL_SESSION_ENERGY, wattHours(5000));
    }

    private void startTransaction(int transactionId) {
        startTransaction(1, transactionId);
    }

    private void startTransaction(int connector, int transactionId) {
        handler.onTransactionStarted(connector, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), transactionId);
    }

    private void endTransaction(int transactionId) {
        handler.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), transactionId));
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
        handler.onMeterValues(1, meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"));

        handler.onStatusNotification(1, status(ChargePointStatus.Available));

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_METER_STOP)), any());
        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_SESSION_ENERGY)), any());
    }

    @Test
    void aStopThatArrivesAfterAvailableStillLogsTheSessionTotal() {
        startTransaction(7);
        handler.onStatusNotification(1, status(ChargePointStatus.Available));

        endTransaction(7);

        assertChannel(CHANNEL_METER_STOP, new QuantityType<>(1600, Units.WATT_HOUR));
        assertChannel(CHANNEL_SESSION_ENERGY, new QuantityType<>(1500, Units.WATT_HOUR));
        verify(callback).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TIMESTAMP_STOP)), any());
    }

    @Test
    void aLateStopLeavesTheNextSessionRunning() {
        startTransaction(7);
        handler.onStatusNotification(1, status(ChargePointStatus.Available));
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
    void aRefreshRepublishesWhatTheChannelLastReported() {
        attachReadyChargePoint();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));
        command(CHANNEL_PAUSE, OnOffType.ON);
        startTransaction(7);
        handler.onMeterValues(1, meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"));
        clearInvocations(callback);

        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);
        command(CHANNEL_PAUSE, RefreshType.REFRESH);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        command(CHANNEL_ID_TAG, RefreshType.REFRESH);
        command(CHANNEL_ENERGY_ACTIVE_IMPORT, RefreshType.REFRESH);

        assertChannel(CHANNEL_CHARGE_LIMIT, new QuantityType<>(16.0, Units.AMPERE));
        assertChannel(CHANNEL_PAUSE, OnOffType.ON);
        assertChannel(CHANNEL_TRANSACTION_ID, new DecimalType(7));
        assertChannel(CHANNEL_ID_TAG, new StringType("tag"));
        assertChannel(CHANNEL_ENERGY_ACTIVE_IMPORT, new QuantityType<>(1.6, Units.KILOWATT_HOUR));
    }

    @Test
    void aRefreshOfAChannelThatNeverReportedStaysQuiet() {
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(16));

        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);
        command(CHANNEL_STATUS, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aRefreshAfterTheStopDoesNotReviveTheTransaction() {
        startTransaction(7);
        endTransaction(7);
        clearInvocations(callback);

        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        command(CHANNEL_SESSION_ENERGY, RefreshType.REFRESH);

        assertChannel(CHANNEL_TRANSACTION_ID, UnDefType.UNDEF);
        assertChannel(CHANNEL_SESSION_ENERGY, new QuantityType<>(1500, Units.WATT_HOUR));
    }

    @Test
    void aRefreshCannotReplayATransactionThatAStopEndedMeanwhile() throws Exception {
        CountDownLatch inRefresh = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean pauseNextReplay = new AtomicBoolean(false);
        OcppConnectorHandler racing = new OcppConnectorHandler(thing) {
            @Override
            protected void updateState(ChannelUID channelUID, State state) {
                if (CHANNEL_TRANSACTION_ID.equals(channelUID.getId()) && state instanceof DecimalType
                        && pauseNextReplay.getAndSet(false)) {
                    inRefresh.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                super.updateState(channelUID, state);
            }
        };
        racing.setCallback(callback);
        racing.onTransactionStarted(1, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 7);
        List<State> seen = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> seen.add(invocation.getArgument(1))).when(callback)
                .stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID)), any());
        pauseNextReplay.set(true);

        Thread refresh = new Thread(
                () -> racing.handleCommand(new ChannelUID(THING_UID, CHANNEL_TRANSACTION_ID), RefreshType.REFRESH));
        Thread stop = new Thread(
                () -> racing.onTransactionStopped(1, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                        java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 7)));
        try {
            refresh.start();
            assertTrue(inRefresh.await(5, TimeUnit.SECONDS));
            stop.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (stop.getState() != Thread.State.TERMINATED && !blockedOn(stop, refresh)) {
                assertTrue(System.nanoTime() < deadline, "the stop neither finished nor waited for the refresh");
                Thread.sleep(1);
            }
        } finally {
            release.countDown();
            refresh.join(5000);
            stop.join(5000);
        }

        assertEquals(UnDefType.UNDEF, seen.get(seen.size() - 1));
    }

    private static boolean blockedOn(Thread waiter, Thread owner) {
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(waiter.threadId());
        return info != null && info.getThreadState() == Thread.State.BLOCKED
                && info.getLockOwnerId() == owner.threadId();
    }

    @Test
    void aReadingMappedWhileTheConnectorIsReassignedIsNotReplayedByARefresh() {
        handler.initialize();
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 2)));
        AtomicBoolean reassigned = new AtomicBoolean();
        when(thing.getChannel(any(ChannelUID.class))).thenAnswer(invocation -> {
            if (reassigned.compareAndSet(false, true)) {
                handler.thingUpdated(thing);
            }
            return mock(Channel.class);
        });

        handler.onMeterValues(1, meterValues("Voltage", null, "V", "230"));
        assertTrue(reassigned.get());
        clearInvocations(callback);
        command(CHANNEL_VOLTAGE, RefreshType.REFRESH);
        command(CHANNEL_TIMESTAMP, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
        assertEquals(OcppConnectorHandler.NOT_SERVING, handler.runServing(1));
    }

    @Test
    void aStatusAppliedWhileTheConnectorIsReassignedIsNotReplayedByARefresh() {
        handler.initialize();
        reassignOnFirstUpdateOf(CHANNEL_STATUS);

        handler.onStatusNotification(1, status(ChargePointStatus.Charging));
        clearInvocations(callback);
        command(CHANNEL_CABLE_CONNECTED, RefreshType.REFRESH);
        command(CHANNEL_AVAILABILITY, RefreshType.REFRESH);
        command(CHANNEL_CHARGING, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
        assertEquals(OcppConnectorHandler.NOT_SERVING, handler.runServing(1));
    }

    @Test
    void aStartAppliedWhileTheConnectorIsReassignedIsNotReplayedByARefresh() {
        handler.initialize();
        reassignOnFirstUpdateOf(CHANNEL_TRANSACTION_ID);

        startTransaction(7);
        clearInvocations(callback);
        command(CHANNEL_ID_TAG, RefreshType.REFRESH);
        command(CHANNEL_METER_START, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
        assertEquals(OcppConnectorHandler.NOT_SERVING, handler.runServing(1));
    }

    private void reassignOnFirstUpdateOf(String channelId) {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 2)));
        AtomicBoolean reassigned = new AtomicBoolean();
        doAnswer(invocation -> {
            if (reassigned.compareAndSet(false, true)) {
                handler.thingUpdated(thing);
            }
            return null;
        }).when(callback).stateUpdated(eq(new ChannelUID(THING_UID, channelId)), any());
    }

    @Test
    void aReadingHandledBetweenDisposeAndInitializeIsNotReplayedByARefresh() {
        handler.initialize();
        handler.dispose();
        handler.onMeterValues(1, meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"));
        handler.initialize();
        clearInvocations(callback);

        command(CHANNEL_ENERGY_ACTIVE_IMPORT, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aReadingRoutedBeforeTheThingMovedToAnotherConnectorIsNotReplayedByARefresh() {
        handler.initialize();
        int run = 1;
        moveToConnector2();

        handler.onMeterValues(run, meterValues("Energy.Active.Import.Register", null, "kWh", "1.6"));
        clearInvocations(callback);
        command(CHANNEL_ENERGY_ACTIVE_IMPORT, RefreshType.REFRESH);
        command(CHANNEL_TIMESTAMP, RefreshType.REFRESH);

        assertEquals(OcppConnectorHandler.NOT_SERVING, handler.runServing(1));
        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void anAvailableRoutedBeforeTheThingMovedLeavesTheNextTransactionOpen() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        startTransaction(7);
        int run = 1;
        moveToConnector2();
        startTransaction(2, 8);

        handler.onStatusNotification(run, status(ChargePointStatus.Available));
        clearInvocations(callback, chargePoint);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        command(CHANNEL_CHARGING, OnOffType.OFF);

        verify(chargePoint, never()).transactionCompleted(anyInt());
        assertChannel(CHANNEL_TRANSACTION_ID, new DecimalType(8));
        verify(chargePoint).send(argThat(r -> r instanceof RemoteStopTransactionRequest stop
                && Integer.valueOf(8).equals(stop.getTransactionId())));
    }

    @Test
    void aStartOrStopRoutedBeforeTheThingMovedLeavesTheNextTransactionAlone() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        int run = 1;
        moveToConnector2();
        startTransaction(2, 8);

        handler.onTransactionStopped(run, new eu.chargetime.ocpp.model.core.StopTransactionRequest(1600,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC), 8));
        handler.onTransactionStarted(run, new eu.chargetime.ocpp.model.core.StartTransactionRequest(1, "tag", 100,
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)), 9);
        clearInvocations(callback, chargePoint);
        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);
        command(CHANNEL_CHARGING, OnOffType.OFF);

        assertChannel(CHANNEL_TRANSACTION_ID, new DecimalType(8));
        verify(chargePoint).send(argThat(r -> r instanceof RemoteStopTransactionRequest stop
                && Integer.valueOf(8).equals(stop.getTransactionId())));
    }

    @Test
    void aLimitCarriedPastAStopIsNotSentOnceTheThingMoved() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        startTransaction(7);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        AtomicBoolean moved = new AtomicBoolean();
        // The move lands between the stop's bookkeeping and the re-send it asked for.
        when(chargePoint.isReady()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                moveToConnector2();
                clearInvocations(chargePoint);
            }
            return true;
        });

        endTransaction(7);

        assertTrue(moved.get());
        verify(chargePoint, never()).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    @Test
    void aStuckWatchdogStillRunningWhenTheThingMovedDoesNotUnlockTheNewConnector() {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("stuckStateRecovery", true)));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        ScheduledExecutorService timer = mock(ScheduledExecutorService.class);
        doReturn(mock(ScheduledFuture.class)).when(timer).schedule(any(Runnable.class), anyLong(), any());
        handler.stuckScheduler = timer;
        handler.initialize();
        handler.onStatusNotification(1, status(ChargePointStatus.Preparing));
        ArgumentCaptor<Runnable> watchdog = ArgumentCaptor.forClass(Runnable.class);
        verify(timer).schedule(watchdog.capture(), anyLong(), any());
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("connectorId", 2, "stuckStateRecovery", true)));
        handler.thingUpdated(thing);
        clearInvocations(chargePoint);

        // Already running when the cancel came, so only the run check stands between it and connector 2.
        watchdog.getValue().run();

        verify(chargePoint, never())
                .send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.UnlockConnectorRequest));
    }

    @Test
    void aStatusRoutedBeforeTheThingMovedLeavesTheNewRunAlone() {
        handler.initialize();
        int run = 1;
        moveToConnector2();
        clearInvocations(callback);

        handler.onStatusNotification(run, status(ChargePointStatus.Preparing));

        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    void aReadingRoutedBeforeTheThingMovedAddsNoChannel() {
        handler.initialize();
        int run = 1;
        moveToConnector2();
        clearInvocations(callback);

        handler.onMeterValues(run, meterValues("SoC", null, "Percent", "62"));

        verify(callback, never()).thingUpdated(any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    void aStartRoutedDuringRecoveryIsNotOverwrittenByTheStoredTransaction() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenAnswer(invocation -> {
            startTransaction(9);
            return 7;
        });
        handler.initialize();
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGING, OnOffType.OFF);

        verify(chargePoint).send(argThat(r -> r instanceof RemoteStopTransactionRequest stop
                && Integer.valueOf(9).equals(stop.getTransactionId())));
    }

    @Test
    void aProfileRefusedAfterTheThingMovedDoesNotSwitchOffTheNewRun() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> answer = holdFirstProfile(chargePoint);
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        moveToConnector2();

        answer.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.NotSupported));
        clearInvocations(chargePoint);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(12));

        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest));
    }

    @Test
    void aProfileAcceptedAfterTheThingMovedLeavesTheNewRunsDeferredLimit() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> answer = holdFirstProfile(chargePoint);
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        moveToConnector2();
        when(chargePoint.isReady()).thenReturn(false);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(12));

        answer.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        clearInvocations(chargePoint);
        when(chargePoint.isReady()).thenReturn(true);
        handler.onChargePointReady();

        assertEquals(12.0, sentLimit(lastProfile(chargePoint)));
    }

    /** The first SetChargingProfile stays unanswered until the test completes it; everything else is Accepted. */
    private static CompletableFuture<eu.chargetime.ocpp.model.Confirmation> holdFirstProfile(
            OcppChargePointHandler chargePoint) {
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> held = new CompletableFuture<>();
        AtomicBoolean first = new AtomicBoolean(true);
        // Mockito answers 0 for an Integer, which would read as a recovered transaction.
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        when(chargePoint.send(any())).thenAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof SetChargingProfileRequest && first.getAndSet(false)) {
                return held;
            }
            return CompletableFuture
                    .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        });
        return held;
    }

    @Test
    void aMoveTakesTheTransactionTheStoreHoldsForTheNewConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        when(chargePoint.recoverTransactionId(2)).thenReturn(8);
        handler.initialize();
        startTransaction(7);

        moveToConnector2();
        clearInvocations(chargePoint);
        command(CHANNEL_CHARGING, OnOffType.OFF);
        handler.onStatusNotification(2, status(ChargePointStatus.Available));

        verify(chargePoint).send(argThat(r -> r instanceof RemoteStopTransactionRequest stop
                && Integer.valueOf(8).equals(stop.getTransactionId())));
        verify(chargePoint, never()).transactionCompleted(7);
    }

    @Test
    void aStopAfterAConfigEditClosesTheTransactionTheNewRunRecovered() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenReturn(null);
        handler.initialize();
        startTransaction(7);
        when(chargePoint.recoverTransactionId(1)).thenReturn(7);
        handler.thingUpdated(thing);

        endTransaction(7);
        clearInvocations(chargePoint);
        command(CHANNEL_CHARGING, OnOffType.OFF);

        verify(chargePoint, never()).send(argThat(r -> r instanceof RemoteStopTransactionRequest));
    }

    @Test
    void aStopRoutedWhileTheNewRunReadsTheStoreIsNotReopenedByIt() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(1)).thenAnswer(invocation -> {
            // The stop is applied before the store lets go of the transaction it closes.
            endTransaction(7);
            return 7;
        });
        handler.initialize();
        clearInvocations(chargePoint);

        command(CHANNEL_CHARGING, OnOffType.OFF);

        verify(chargePoint, never()).send(argThat(r -> r instanceof RemoteStopTransactionRequest));
    }

    @Test
    void aProfileFailingWhileTheThingIsDisposedLeavesNoRetryBehind() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.recoverTransactionId(anyInt())).thenReturn(null);
        handler.profileRetryMillis = 20;
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> held = new CompletableFuture<>();
        AtomicInteger twelves = new AtomicInteger();
        when(chargePoint.send(any())).thenAnswer(invocation -> {
            if (invocation.getArgument(0) instanceof SetChargingProfileRequest request) {
                if (sentLimit(request) == 10) {
                    return held;
                }
                if (twelves.incrementAndGet() == 1) {
                    return CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("no answer"));
                }
            }
            return CompletableFuture
                    .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        });
        handler.initialize();
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        // The old run's profile goes unanswered while the Thing is being torn down.
        doAnswer(invocation -> {
            held.completeExceptionally(new java.util.concurrent.TimeoutException("no answer"));
            return null;
        }).when(chargePoint).unregisterConnector(anyInt(), any());
        handler.thingUpdated(thing);

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(12));

        verify(chargePoint, timeout(2000).times(2))
                .send(argThat(r -> r instanceof SetChargingProfileRequest request && sentLimit(request) == 12));
    }

    @Test
    void aProfileClaimedBeforeTheThingMovedGoesToTheConnectorItWasClaimedFor() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        AtomicInteger reads = new AtomicInteger();
        // The third read is the send's own check, after the claim and before the dispatch.
        when(chargePoint.getCapabilities()).thenAnswer(invocation -> {
            if (reads.incrementAndGet() == 3) {
                moveToConnector2();
            }
            return ChargerCapabilities.unknown();
        });

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        assertTrue(reads.get() >= 3);
        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest request
                && request.getConnectorId() == 1 && sentLimit(request) == 10));
    }

    @Test
    void aRememberedStopClaimedBeforeTheThingMovedIsReleasedOnItsOwnConnector() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        when(chargePoint.isReady()).thenReturn(false);
        handler.initialize();
        when(chargePoint.isReady()).thenReturn(true);
        AtomicBoolean moved = new AtomicBoolean();
        when(thing.getProperties()).thenAnswer(invocation -> {
            if (moved.compareAndSet(false, true)) {
                moveToConnector2();
            }
            return Map.of(PROPERTY_PERSISTED_STOP, "true");
        });

        handler.onChargePointReady();

        assertTrue(moved.get());
        verify(chargePoint).send(argThat(r -> r instanceof ClearChargingProfileRequest clear
                && Integer.valueOf(1).equals(clear.getConnectorId())));
    }

    @Test
    void aLimitCommandedWhileTheThingReinitialisesStillGoesOut() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        AtomicBoolean reinitialised = new AtomicBoolean();
        when(chargePoint.getCapabilities()).thenAnswer(invocation -> {
            if (reinitialised.compareAndSet(false, true)) {
                handler.thingUpdated(thing);
                clearInvocations(chargePoint);
            }
            return ChargerCapabilities.unknown();
        });

        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));

        assertTrue(reinitialised.get());
        verify(chargePoint)
                .send(argThat(r -> r instanceof SetChargingProfileRequest request && sentLimit(request) == 10));
    }

    private void moveToConnector2() {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 2)));
        handler.thingUpdated(thing);
    }

    @Test
    void anUnlockOverlappingDisposeIsNotReplayedByARefresh() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.initialize();
        when(chargePoint.send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.UnlockConnectorRequest)))
                .thenAnswer(invocation -> {
                    handler.dispose();
                    handler.initialize();
                    return new CompletableFuture<>();
                });

        command(CHANNEL_UNLOCK, OnOffType.ON);
        clearInvocations(callback);
        command(CHANNEL_UNLOCK, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @Test
    void aRefreshAfterDisposeDoesNotReplayTheOldSession() {
        startTransaction(7);
        handler.dispose();
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("connectorId", new java.math.BigDecimal(2))));
        handler.initialize();
        clearInvocations(callback);

        command(CHANNEL_TRANSACTION_ID, RefreshType.REFRESH);

        // The new run has no transaction of its own yet, so it says so rather than staying silent.
        verify(callback, never()).stateUpdated(any(), eq(new DecimalType(7)));
    }

    @Test
    void aProfileAnsweredAfterDisposeIsNotReplayedByARefresh() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> late = new CompletableFuture<>();
        when(chargePoint.send(argThat(r -> r instanceof SetChargingProfileRequest))).thenReturn(late);
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest));
        handler.dispose();
        handler.initialize();
        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        late.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        clearInvocations(callback);
        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), any());
    }

    @Test
    void aProfileConfirmedWhileTheConnectorIsDisposedIsNotReplayedByARefresh() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        AtomicBoolean disposed = new AtomicBoolean();
        SetChargingProfileConfirmation accepted = new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted) {
            @Override
            public ChargingProfileStatus getStatus() {
                if (disposed.compareAndSet(false, true)) {
                    handler.dispose();
                }
                return super.getStatus();
            }
        };
        when(chargePoint.send(argThat(r -> r instanceof SetChargingProfileRequest)))
                .thenReturn(CompletableFuture.completedFuture(accepted));
        command(CHANNEL_CHARGE_LIMIT, new DecimalType(10));
        verify(chargePoint).send(argThat(r -> r instanceof SetChargingProfileRequest));
        assertTrue(disposed.get());
        handler.initialize();
        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        clearInvocations(callback);
        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(eq(new ChannelUID(THING_UID, CHANNEL_CHARGE_LIMIT)), any());
    }

    @Test
    void aMeterPollOutstandingAtDisposeDoesNotHoldBackPollingAfterReinitialize() throws InterruptedException {
        when(thing.getConfiguration())
                .thenReturn(new Configuration(Map.of("refreshInterval", new java.math.BigDecimal(1))));
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        AtomicInteger polls = new AtomicInteger();
        CountDownLatch disposedWhileSending = new CountDownLatch(1);
        when(chargePoint.send(argThat(OcppConnectorHandlerTest::isMeterPoll))).thenAnswer(invocation -> {
            if (polls.incrementAndGet() == 2) {
                handler.dispose();
                disposedWhileSending.countDown();
            }
            return new CompletableFuture<>();
        });
        handler.initialize();
        verify(chargePoint, timeout(3000)).send(argThat(OcppConnectorHandlerTest::isMeterPoll));

        handler.dispose();
        handler.initialize();
        assertTrue(disposedWhileSending.await(3, TimeUnit.SECONDS));
        handler.initialize();

        verify(chargePoint, timeout(3000).times(3)).send(argThat(OcppConnectorHandlerTest::isMeterPoll));
        handler.dispose();
    }

    private static boolean isMeterPoll(Request request) {
        return request instanceof eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest trigger && trigger
                .getRequestedMessage() == eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType.MeterValues;
    }

    @Test
    void aRefreshNeverAsksTheCharger() {
        OcppChargePointHandler chargePoint = attachReadyChargePoint();
        handler.onStatusNotification(1, status(ChargePointStatus.Charging));
        clearInvocations(chargePoint);

        command(CHANNEL_STATUS, RefreshType.REFRESH);
        command(CHANNEL_CHARGE_LIMIT, RefreshType.REFRESH);

        verify(chargePoint, never()).send(any());
    }
}
