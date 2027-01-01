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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.ocpp.internal.transport.ChargerCapabilities;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.UnDefType;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.chargetime.ocpp.CallErrorException;
import eu.chargetime.ocpp.model.Confirmation;
import eu.chargetime.ocpp.model.Request;
import eu.chargetime.ocpp.model.core.ChargePointErrorCode;
import eu.chargetime.ocpp.model.core.ChargePointStatus;
import eu.chargetime.ocpp.model.core.ChargingRateUnitType;
import eu.chargetime.ocpp.model.core.ChargingSchedule;
import eu.chargetime.ocpp.model.core.GetConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.KeyValueType;
import eu.chargetime.ocpp.model.core.RemoteStartStopStatus;
import eu.chargetime.ocpp.model.core.RemoteStopTransactionConfirmation;
import eu.chargetime.ocpp.model.core.RemoteStopTransactionRequest;
import eu.chargetime.ocpp.model.core.StartTransactionRequest;
import eu.chargetime.ocpp.model.core.StatusNotificationRequest;
import eu.chargetime.ocpp.model.core.UnlockConnectorRequest;
import eu.chargetime.ocpp.model.smartcharging.ChargingProfileStatus;
import eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileRequest;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileConfirmation;
import eu.chargetime.ocpp.model.smartcharging.SetChargingProfileRequest;

/**
 * Tests that a connector holds a command sent before its charge point is ready, then sends it once
 * the charge point becomes ready, along with charge-limit conversion and coalescing behaviour.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null" })
class OcppConnectorReadinessTest {

    private static final ThingUID CP_UID = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "charger");
    private static final ThingUID CONN_UID = new ThingUID(THING_TYPE_CONNECTOR, "server", "charger", "c1");

    private final AtomicBoolean ready = new AtomicBoolean(false);
    private @NonNullByDefault({}) OcppChargePointHandler parent;
    private @NonNullByDefault({}) OcppConnectorHandler handler;
    private @NonNullByDefault({}) ThingHandlerCallback callback;

    @BeforeEach
    void setUp() {
        parent = mock(OcppChargePointHandler.class);
        when(parent.isReady()).thenAnswer(invocation -> ready.get());
        when(parent.getChargePointId()).thenReturn("charger");
        when(parent.getCapabilities()).thenReturn(ChargerCapabilities.unknown());
        when(parent.recoverTransactionId(anyInt())).thenReturn(null);
        when(parent.send(any())).thenReturn(
                CompletableFuture.completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted)));

        when(parent.send(any(), any())).thenAnswer(invocation -> {
            BooleanSupplier wanted = invocation.getArgument(1);
            return wanted.getAsBoolean() ? parent.send((Request) invocation.getArgument(0))
                    : CompletableFuture.failedFuture(new IllegalStateException("withdrawn"));
        });
        when(parent.getServerUID()).thenReturn(new ThingUID(THING_TYPE_SERVER, "server"));

        Bridge parentThing = mock(Bridge.class);
        when(parentThing.getHandler()).thenReturn(parent);

        Thing connThing = mock(Thing.class);
        when(connThing.getUID()).thenReturn(CONN_UID);
        when(connThing.getThingTypeUID()).thenReturn(THING_TYPE_CONNECTOR);
        when(connThing.getBridgeUID()).thenReturn(CP_UID);
        when(connThing.getConfiguration()).thenReturn(new Configuration(Map.of("connectorId", 1)));
        when(connThing.getChannels()).thenReturn(List.of());
        when(connThing.getProperties()).thenReturn(Map.of());

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(CP_UID)).thenReturn(parentThing);

        handler = new OcppConnectorHandler(connThing);
        handler.setCallback(callback);
        handler.initialize();
    }

    private static boolean isSetChargingProfile(Request request) {
        return request instanceof SetChargingProfileRequest;
    }

    private static ChargerCapabilities capsWithoutSmartCharging() {
        KeyValueType profiles = new KeyValueType("SupportedFeatureProfiles", Boolean.TRUE);
        profiles.setValue("Core,FirmwareManagement,RemoteTrigger");
        GetConfigurationConfirmation confirmation = new GetConfigurationConfirmation();
        confirmation.setConfigurationKey(new KeyValueType[] { profiles });
        return ChargerCapabilities.from(confirmation);
    }

    @Test
    void aChargerWithoutSmartChargingIsNeverSentAProfile() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithoutSmartCharging());

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_PAUSE), OnOffType.ON);

        verify(parent, never()).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    private static ChargerCapabilities capsWithRateUnit(String allowedUnits) {
        KeyValueType profiles = new KeyValueType("SupportedFeatureProfiles", Boolean.TRUE);
        profiles.setValue("Core,SmartCharging");
        KeyValueType unit = new KeyValueType("ChargingScheduleAllowedChargingRateUnit", Boolean.TRUE);
        unit.setValue(allowedUnits);
        GetConfigurationConfirmation confirmation = new GetConfigurationConfirmation();
        confirmation.setConfigurationKey(new KeyValueType[] { profiles, unit });
        return ChargerCapabilities.from(confirmation);
    }

    private List<Request> captureAcceptedSends() {
        List<Request> sent = new java.util.ArrayList<>();
        when(parent.send(any())).thenAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return CompletableFuture
                    .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        });
        return sent;
    }

    private static ChargingSchedule firstSchedule(List<Request> sent) {
        SetChargingProfileRequest profile = (SetChargingProfileRequest) sent.stream()
                .filter(OcppConnectorReadinessTest::isSetChargingProfile).findFirst().orElseThrow();
        return profile.getCsChargingProfiles().getChargingSchedule();
    }

    @Test
    void aPowerOnlyChargerGetsTheAmpsLimitConvertedToWatts() {
        // Defaults: 230 V, 1 phase.
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Power"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        ChargingSchedule schedule = firstSchedule(sent);
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.W, schedule.getChargingRateUnit());
        org.junit.jupiter.api.Assertions.assertEquals(3680.0,
                schedule.getChargingSchedulePeriod()[0].getLimit().doubleValue());
    }

    @Test
    void aWattsPowerLimitIsSentDirectlyWhenTheChargerAcceptsPower() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current,Power"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_POWER_LIMIT), new QuantityType<>(3000, Units.WATT));

        ChargingSchedule schedule = firstSchedule(sent);
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.W, schedule.getChargingRateUnit());
        org.junit.jupiter.api.Assertions.assertEquals(3000.0,
                schedule.getChargingSchedulePeriod()[0].getLimit().doubleValue());
    }

    @Test
    void aPowerLimitOnACurrentOnlyChargerGoesOutAsAmpsRoundedDown() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_POWER_LIMIT), new QuantityType<>(3000, Units.WATT));

        ChargingSchedule schedule = firstSchedule(sent);
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.A, schedule.getChargingRateUnit());
        org.junit.jupiter.api.Assertions.assertEquals(13.0,
                schedule.getChargingSchedulePeriod()[0].getLimit().doubleValue());
        verify(callback).stateUpdated(new ChannelUID(CONN_UID, CHANNEL_POWER_LIMIT),
                new QuantityType<>(3000.0, Units.WATT));
    }

    @Test
    void aZeroPowerLimitOnACurrentOnlyChargerStopsInsteadOfClearing() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_POWER_LIMIT), new QuantityType<>(0, Units.WATT));

        org.junit.jupiter.api.Assertions.assertEquals(0.0,
                firstSchedule(sent).getChargingSchedulePeriod()[0].getLimit().doubleValue());
        org.junit.jupiter.api.Assertions.assertTrue(sent.stream()
                .noneMatch(eu.chargetime.ocpp.model.smartcharging.ClearChargingProfileRequest.class::isInstance));
    }

    @Test
    void aProfileTheChargerNeverAnsweredIsSentAgainWhileTheSessionStaysUp() {
        ready.set(true);
        handler.profileRetryMillis = 50;
        java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> sends.getAndIncrement() == 0
                        ? CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("no response"))
                        : CompletableFuture
                                .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted)));

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(6, Units.AMPERE));

        verify(parent, org.mockito.Mockito.timeout(2000).times(2))
                .send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
        verify(callback, org.mockito.Mockito.timeout(2000)).stateUpdated(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT),
                new QuantityType<>(6.0, Units.AMPERE));
    }

    @Test
    void aChargerThatNeverAnswersIsOnlyRetriedAFewTimes() {
        ready.set(true);
        handler.profileRetryMillis = 20;
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenReturn(CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("no response")));

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(6, Units.AMPERE));

        verify(parent, org.mockito.Mockito.after(1000).times(4))
                .send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aCurrentChargerStillGetsAmpsUnconverted() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        ChargingSchedule schedule = firstSchedule(sent);
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.A, schedule.getChargingRateUnit());
        org.junit.jupiter.api.Assertions.assertEquals(16.0,
                schedule.getChargingSchedulePeriod()[0].getLimit().doubleValue());
    }

    @Test
    void hardwareMaxCurrentPublishesTheWholeAmpereActuallySent() {
        // The hardware-max key takes whole amperes: 16.4 A rounds to 16 A and the channel reports the rounded
        // value.
        ready.set(true);
        List<Request> sent = new java.util.ArrayList<>();
        when(parent.send(argThat(r -> r instanceof eu.chargetime.ocpp.model.core.ChangeConfigurationRequest)))
                .thenAnswer(inv -> {
                    sent.add(inv.getArgument(0));
                    return CompletableFuture
                            .completedFuture(new eu.chargetime.ocpp.model.core.ChangeConfigurationConfirmation(
                                    eu.chargetime.ocpp.model.core.ConfigurationStatus.Accepted));
                });
        OcppConnectorHandler connector = newConnector(Map.of("connectorId", 1, "hardwareMaxCurrentKey", "MaxCurrent"));

        connector.handleCommand(new ChannelUID(CONN_UID, CHANNEL_HARDWARE_MAX_CURRENT),
                new QuantityType<>(16.4, Units.AMPERE));

        org.junit.jupiter.api.Assertions.assertEquals("16",
                ((eu.chargetime.ocpp.model.core.ChangeConfigurationRequest) sent.get(0)).getValue(),
                "the whole-ampere value must go on the wire");
        verify(callback).stateUpdated(
                org.mockito.ArgumentMatchers.eq(new ChannelUID(CONN_UID, CHANNEL_HARDWARE_MAX_CURRENT)),
                org.mockito.ArgumentMatchers.eq(new QuantityType<>(16, Units.AMPERE)));
    }

    @Test
    void aRequestedPhaseCountIsPutOnTheProfile() {
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_NUMBER_PHASES), new DecimalType(1));
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        org.junit.jupiter.api.Assertions.assertEquals(Integer.valueOf(1),
                firstSchedule(sent).getChargingSchedulePeriod()[0].getNumberPhases());
    }

    @Test
    void aPhaseCountWithoutALimitDoesNotClearTheLimitTheChargerHolds() {
        ready.set(true);

        handler.handleCommand(channel(CHANNEL_NUMBER_PHASES), new DecimalType(1));

        verify(parent, never()).send(any());
    }

    @Test
    void aPhaseCountIsSentAtOnceWhenAPowerLimitIsSet() {
        ready.set(true);
        handler.handleCommand(channel(CHANNEL_POWER_LIMIT), new QuantityType<>(3600, Units.WATT));

        handler.handleCommand(channel(CHANNEL_NUMBER_PHASES), new DecimalType(1));

        verify(parent).send(argThat(OcppConnectorReadinessTest::asksForOnePhase));
    }

    @Test
    void withNoPhaseCountTheProfileKeepsTheDefault() {
        // Unset ⇒ numberPhases stays at the library schedule-period default of 3.
        ready.set(true);
        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current"));
        List<Request> sent = captureAcceptedSends();

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        org.junit.jupiter.api.Assertions.assertEquals(Integer.valueOf(3),
                firstSchedule(sent).getChargingSchedulePeriod()[0].getNumberPhases());
    }

    @Test
    void aLimitSetBeforeTheChargePointIsReadyIsHeldThenSentWhenItBecomesReady() {
        ready.set(false);
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        verify(parent, never()).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));

        ready.set(true);
        handler.onChargePointReady();

        verify(parent).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    private void assertLimitNeverPublished(double amps) {
        verify(callback, never()).stateUpdated(
                org.mockito.ArgumentMatchers.eq(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT)),
                argThat(state -> state instanceof QuantityType<?> quantity && quantity.doubleValue() == amps));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anAcceptedOlderRequestPublishesWhenTheNewerOneIsRejected() {
        ready.set(true);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> first = new CompletableFuture<>();
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> second = new CompletableFuture<>();
        when(parent.send(any())).thenReturn(first, second);

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(20, Units.AMPERE));

        first.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        second.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Rejected));

        verify(callback).stateUpdated(org.mockito.ArgumentMatchers.eq(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT)),
                argThat(state -> state instanceof QuantityType<?> quantity && quantity.doubleValue() == 10.0));
        assertLimitNeverPublished(20.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aLateStaleConfirmationCannotOverwriteANewerResult() {
        ready.set(true);
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> first = new CompletableFuture<>();
        CompletableFuture<eu.chargetime.ocpp.model.Confirmation> second = new CompletableFuture<>();
        when(parent.send(any())).thenReturn(first, second);

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(20, Units.AMPERE));

        second.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        verify(callback).stateUpdated(org.mockito.ArgumentMatchers.eq(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT)),
                argThat(state -> state instanceof QuantityType<?> quantity && quantity.doubleValue() == 20.0));

        first.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        assertLimitNeverPublished(10.0);
    }

    @Test
    void aLimitCaughtMidCoalesceWindowIsReappliedAfterAnOfflineBlip() {
        OcppConnectorHandler coalescing = newConnector(Map.of("connectorId", 1, "profileMinIntervalMs", 100));

        ready.set(true);
        coalescing.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        verify(parent, org.mockito.Mockito.timeout(1000).times(1))
                .send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
        coalescing.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        coalescing
                .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_OFFLINE, null));
        ready.set(false);
        verify(parent, org.mockito.Mockito.after(400).times(1))
                .send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));

        ready.set(true);
        coalescing.onChargePointReady();
        verify(parent, org.mockito.Mockito.timeout(1000).times(2))
                .send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aLimitCaughtMidCoalesceWindowIsSentAfterAThingEdit() {
        OcppConnectorHandler coalescing = newConnector(Map.of("connectorId", 1, "profileMinIntervalMs", 2000));
        ready.set(true);
        List<Request> sent = captureAcceptedSends();
        coalescing.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        coalescing.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        coalescing.dispose();
        coalescing.initialize();

        verify(callback, timeout(5000)).stateUpdated(channel(CHANNEL_CHARGE_LIMIT),
                new QuantityType<>(16, Units.AMPERE));
        assertEquals(2, sent.stream().filter(OcppConnectorReadinessTest::isSetChargingProfile).count());
    }

    @Test
    void anOlderProfileAcceptedDuringAThingEditLeavesTheWaitingLimitDue() {
        OcppConnectorHandler coalescing = newConnector(Map.of("connectorId", 1, "profileMinIntervalMs", 60_000));
        ready.set(true);
        CompletableFuture<Confirmation> older = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile))).thenReturn(older);
        coalescing.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        coalescing.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        coalescing.dispose();
        older.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        ready.set(false);
        coalescing.thingUpdated(connectorThing(Map.of("connectorId", 1)));
        List<Request> sent = captureAcceptedSends();
        ready.set(true);
        coalescing.onChargePointReady();

        assertEquals(16.0, firstSchedule(sent).getChargingSchedulePeriod()[0].getLimit());
    }

    @Test
    void anOlderProfileAcceptedWhileTheChargerIsAwayLeavesTheWaitingLimitDue() {
        ready.set(true);
        CompletableFuture<Confirmation> older = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile))).thenReturn(older);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        ready.set(false);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        older.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));

        List<Request> sent = captureAcceptedSends();
        ready.set(true);
        handler.onChargePointReady();

        assertEquals(16.0, firstSchedule(sent).getChargingSchedulePeriod()[0].getLimit());
    }

    @Test
    void aWaitingLimitIsNotSentToAnotherConnector() {
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        handler.thingUpdated(connectorThing(Map.of("connectorId", 2)));
        ready.set(true);
        handler.onChargePointReady();

        verify(parent, never()).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aLimitThatFailsAfterTheThingMovedIsNotSentToTheNewConnector() {
        ready.set(true);
        CompletableFuture<Confirmation> unanswered = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile))).thenReturn(unanswered);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        handler.thingUpdated(connectorThing(Map.of("connectorId", 2)));
        unanswered.completeExceptionally(new IllegalStateException("Charger charger disconnected"));
        handler.onChargePointReady();

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aLimitWhoseFailureIsBeingHandledWhileTheThingMovesIsNotSentToTheNewConnector() {
        ready.set(true);
        CompletableFuture<Confirmation> unanswered = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile))).thenReturn(unanswered);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        AtomicInteger looks = new AtomicInteger();

        // The second look at the cause comes after the answer was found current and before the limit is deferred.
        unanswered.completeExceptionally(new CompletionException("Charger charger disconnected", null) {
            private static final long serialVersionUID = 1L;

            @Override
            public synchronized @Nullable Throwable getCause() {
                if (looks.incrementAndGet() == 2) {
                    handler.thingUpdated(connectorThing(Map.of("connectorId", 2)));
                }
                return null;
            }
        });
        handler.onChargePointReady();

        verify(parent).registerConnector(2, handler);
        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aClearThatFailsAfterTheThingMovedIsNotSentToTheNewConnector() {
        ready.set(true);
        CompletableFuture<Confirmation> unanswered = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isClearChargingProfile))).thenReturn(unanswered);
        handler.handleCommand(channel(CHANNEL_CLEAR_LIMIT), OnOffType.ON);

        handler.thingUpdated(connectorThing(Map.of("connectorId", 2)));
        unanswered.completeExceptionally(new IllegalStateException("Charger charger disconnected"));
        handler.onChargePointReady();

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isClearChargingProfile));
    }

    @Test
    void aWaitingLimitIsNotSentToAnotherChargePoint() {
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        ThingUID otherUid = new ThingUID(THING_TYPE_CHARGEPOINT, "server", "other");
        Bridge other = mock(Bridge.class);
        when(other.getHandler()).thenReturn(parent);
        when(callback.getBridge(otherUid)).thenReturn(other);
        Thing moved = connectorThing(Map.of("connectorId", 1));
        when(moved.getBridgeUID()).thenReturn(otherUid);

        handler.thingUpdated(moved);
        ready.set(true);
        handler.onChargePointReady();

        verify(parent, never()).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void pausingSendsZeroAmpsAndUnpausingRestoresTheLimit() {
        ready.set(true);
        List<Request> sent = new java.util.ArrayList<>();
        when(parent.send(any())).thenAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return CompletableFuture
                    .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));
        });

        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_PAUSE), OnOffType.ON);
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_PAUSE), OnOffType.OFF);

        List<Double> limits = sent.stream().filter(OcppConnectorReadinessTest::isSetChargingProfile)
                .map(r -> ((SetChargingProfileRequest) r).getCsChargingProfiles().getChargingSchedule()
                        .getChargingSchedulePeriod()[0].getLimit().doubleValue())
                .toList();
        org.junit.jupiter.api.Assertions.assertEquals(List.of(16.0, 0.0, 16.0), limits,
                "pause should send 0 A and unpause should restore 16 A");
    }

    @Test
    void aTransientStateDoesNotAutoUnlockWhenStuckRecoveryIsOff() {
        ready.set(true);
        handler.onStatusNotification(
                new StatusNotificationRequest(1, ChargePointErrorCode.NoError, ChargePointStatus.Preparing),
                handler.outlet());

        verify(parent, org.mockito.Mockito.after(300).never()).send(argThat(r -> r instanceof UnlockConnectorRequest));
    }

    @Test
    void meterValuesPollingCoalescesWhileAPreviousPollIsOutstanding() {
        ready.set(true);
        when(parent.send(argThat(OcppConnectorReadinessTest::isMeterValuesTrigger)))
                .thenAnswer(inv -> new CompletableFuture<>());
        OcppConnectorHandler polling = newConnector(Map.of("connectorId", 1, "refreshInterval", 1));

        try {
            verify(parent, org.mockito.Mockito.after(3200).times(1))
                    .send(argThat(OcppConnectorReadinessTest::isMeterValuesTrigger));
        } finally {
            polling.dispose();
        }
    }

    private static boolean isMeterValuesTrigger(Request request) {
        return request instanceof eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest trigger && trigger
                .getRequestedMessage() == eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType.MeterValues;
    }

    private static Thing connectorThing(Map<String, Object> config) {
        Thing connThing = mock(Thing.class);
        when(connThing.getUID()).thenReturn(CONN_UID);
        when(connThing.getThingTypeUID()).thenReturn(THING_TYPE_CONNECTOR);
        when(connThing.getBridgeUID()).thenReturn(CP_UID);
        when(connThing.getConfiguration()).thenReturn(new Configuration(config));
        when(connThing.getChannels()).thenReturn(List.of());
        when(connThing.getProperties()).thenReturn(Map.of());
        return connThing;
    }

    private OcppConnectorHandler newConnector(Map<String, Object> config) {
        OcppConnectorHandler connector = new OcppConnectorHandler(connectorThing(config));
        connector.setCallback(callback);
        connector.initialize();
        return connector;
    }

    private void answerProfilesWith(ChargingProfileStatus status) {
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenReturn(CompletableFuture.completedFuture(new SetChargingProfileConfirmation(status)));
    }

    private void failProfilesWith(String errorCode) {
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenReturn(CompletableFuture.failedFuture(new CallErrorException(errorCode, "refused", null)));
    }

    private static ChannelUID channel(String channelId) {
        return new ChannelUID(CONN_UID, channelId);
    }

    private static boolean isClearChargingProfile(Request request) {
        return request instanceof ClearChargingProfileRequest;
    }

    private static boolean isChargingProfileMessage(Request request) {
        return isSetChargingProfile(request) || isClearChargingProfile(request);
    }

    @Test
    void aNotSupportedProfileStopsEveryFurtherProfileIncludingAPause() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aPlainRejectedLeavesSmartChargingOn() {
        // A CHARX answers Rejected to a TxProfile outside a transaction and takes the next profile fine.
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.Rejected);

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aNotSupportedCallErrorStopsThemToo() {
        ready.set(true);
        failProfilesWith("NotSupported");

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aNotImplementedCallErrorStopsThemToo() {
        ready.set(true);
        failProfilesWith("NotImplemented");

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    private static boolean asksForPhases(Request request, int phases) {
        return request instanceof SetChargingProfileRequest profile && Integer.valueOf(phases).equals(
                profile.getCsChargingProfiles().getChargingSchedule().getChargingSchedulePeriod()[0].getNumberPhases());
    }

    private static boolean asksForOnePhase(Request request) {
        return asksForPhases(request, 1);
    }

    private static boolean isProfileOnDefaultPhases(Request request) {
        return asksForPhases(request, 3);
    }

    @Test
    void aRefusedPhaseCountIsResentOnceOnThreePhasesAndLeavesSmartChargingOn() {
        ready.set(true);
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> CompletableFuture.completedFuture(new SetChargingProfileConfirmation(
                        asksForOnePhase(invocation.getArgument(0)) ? ChargingProfileStatus.NotSupported
                                : ChargingProfileStatus.Accepted)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_NUMBER_PHASES), new DecimalType(1));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::asksForOnePhase));
        verify(parent, times(3)).send(argThat(OcppConnectorReadinessTest::isProfileOnDefaultPhases));
        verify(callback).stateUpdated(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        verify(callback, never()).stateUpdated(eq(channel(CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
    }

    @Test
    void aProfileRefusedOnOneAndOnThreePhasesStopsProfilesAfterOneResend() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);

        handler.handleCommand(channel(CHANNEL_NUMBER_PHASES), new DecimalType(1));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::asksForOnePhase));
        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isProfileOnDefaultPhases));
    }

    @Test
    void aRefusedProfileAskingForThreePhasesIsNotResentAndStopsProfiles() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);

        handler.handleCommand(channel(CHANNEL_NUMBER_PHASES), new DecimalType(3));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aRefusedTxProfileLeavesSmartChargingOn() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);
        handler.onTransactionStarted(mock(StartTransactionRequest.class), 7, handler.outlet());

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aRefusedChargePointMaxProfileLeavesSmartChargingOn() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);
        OcppConnectorHandler capped = newConnector(
                Map.of("connectorId", 1, "profilePurpose", PURPOSE_CHARGE_POINT_MAX));

        capped.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        capped.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aRefusedWattProfileLeavesSmartChargingOn() {
        ready.set(true);
        failProfilesWith("NotSupported");

        handler.handleCommand(channel(CHANNEL_POWER_LIMIT), new QuantityType<>(3000, Units.WATT));
        handler.handleCommand(channel(CHANNEL_POWER_LIMIT), new QuantityType<>(2000, Units.WATT));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aStaleNotSupportedAfterANewerAcceptedDoesNotStopProfiles() {
        ready.set(true);
        CompletableFuture<Confirmation> first = new CompletableFuture<>();
        AtomicInteger sends = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> sends.getAndIncrement() == 0 ? first
                        : CompletableFuture
                                .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        first.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.NotSupported));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(12, Units.AMPERE));

        verify(parent, times(3)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
        verify(callback, never()).stateUpdated(eq(channel(CHANNEL_CHARGE_LIMIT)), eq(UnDefType.UNDEF));
    }

    @Test
    void aRefusalAfterABootIsLoggedAgain() {
        LoggerContext logging = (LoggerContext) LoggerFactory.getILoggerFactory();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logging.getLogger(OcppConnectorHandler.class).addAppender(appender);
        try {
            ready.set(true);
            answerProfilesWith(ChargingProfileStatus.NotSupported);
            handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
            handler.onChargerBooted();
            handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

            assertEquals(2, appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count());
        } finally {
            logging.getLogger(OcppConnectorHandler.class).detachAppender(appender);
        }
    }

    @Test
    void anOrdinarySendFailureIsStillRetriedOnceTheChargePointIsReadyAgain() {
        ready.set(true);
        AtomicInteger sends = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> sends.getAndIncrement() == 0
                        ? CompletableFuture.failedFuture(new IllegalStateException("Charger charger disconnected"))
                        : CompletableFuture
                                .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.onChargePointReady();

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aCallErrorWithAnotherCodeTakesTheOrdinaryRetryPath() {
        ready.set(true);
        AtomicInteger sends = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> sends.getAndIncrement() == 0
                        ? CompletableFuture.failedFuture(new CallErrorException("GenericError", "busy", null))
                        : CompletableFuture
                                .completedFuture(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.onChargePointReady();

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void theBackoffOutlivesAReconnectAndEndsOnlyOnAFreshBoot() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.onChargePointReady();
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));

        handler.onChargerBooted();
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(12, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aConfigEditClearsTheBackoff() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));

        handler.thingUpdated(handler.getThing());
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(12, Units.AMPERE));

        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void theControlChannelsStopReportingALimitTheBindingNoLongerHolds() {
        ready.set(true);
        AtomicInteger answered = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> CompletableFuture.completedFuture(new SetChargingProfileConfirmation(
                        answered.getAndIncrement() == 0 ? ChargingProfileStatus.Accepted
                                : ChargingProfileStatus.NotSupported)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        clearInvocations(callback);
        handler.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);

        for (String channelId : List.of(CHANNEL_CHARGE_LIMIT, CHANNEL_POWER_LIMIT, CHANNEL_NUMBER_PHASES,
                CHANNEL_PAUSE)) {
            verify(callback).stateUpdated(eq(channel(channelId)), eq(UnDefType.UNDEF));
        }
        verify(callback, never()).stateUpdated(eq(channel(CHANNEL_CHARGE_LIMIT)),
                argThat(state -> state instanceof QuantityType<?>));
    }

    @Test
    void aProfileStillInFlightCannotRepublishALimitTheBackoffJustCleared() {
        ready.set(true);
        CompletableFuture<Confirmation> first = new CompletableFuture<>();
        CompletableFuture<Confirmation> second = new CompletableFuture<>();
        AtomicInteger sends = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> sends.getAndIncrement() == 0 ? first : second);

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));
        second.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.NotSupported));
        clearInvocations(callback);
        first.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.Accepted));

        verify(callback, never()).stateUpdated(eq(channel(CHANNEL_CHARGE_LIMIT)),
                argThat(state -> state instanceof QuantityType<?>));
    }

    @Test
    void disableSmartChargingNeverSendsEvenTheFirstProfile() {
        ready.set(true);
        OcppConnectorHandler off = newConnector(Map.of("connectorId", 1, "disableSmartCharging", true));

        off.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        off.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);

        verify(parent, never()).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aPauseCoalescedBeforeTheRefusalNeverGoesOut() {
        ready.set(true);
        CompletableFuture<Confirmation> firstAnswer = new CompletableFuture<>();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile))).thenReturn(firstAnswer);
        OcppConnectorHandler coalescing = newConnector(Map.of("connectorId", 1, "profileMinIntervalMs", 200));

        coalescing.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        coalescing.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);
        firstAnswer.complete(new SetChargingProfileConfirmation(ChargingProfileStatus.NotSupported));

        verify(parent, after(600).times(1)).send(argThat(OcppConnectorReadinessTest::isChargingProfileMessage));
    }

    @Test
    void aPauseTheBackoffSwallowedDoesNotGateTheLimitAfterABoot() {
        ready.set(true);
        answerProfilesWith(ChargingProfileStatus.NotSupported);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);

        handler.onChargerBooted();
        answerProfilesWith(ChargingProfileStatus.Accepted);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        ArgumentCaptor<Request> sent = ArgumentCaptor.forClass(Request.class);
        verify(parent, times(2)).send(sent.capture());
        SetChargingProfileRequest resent = (SetChargingProfileRequest) sent.getAllValues().get(1);
        assertEquals(10.0, resent.getCsChargingProfiles().getChargingSchedule().getChargingSchedulePeriod()[0]
                .getLimit().doubleValue());
    }

    @Test
    void aPauseRefusedOnTheWireDoesNotGateTheLimitAfterABoot() {
        ready.set(true);
        AtomicInteger answered = new AtomicInteger();
        when(parent.send(argThat(OcppConnectorReadinessTest::isSetChargingProfile)))
                .thenAnswer(invocation -> CompletableFuture.completedFuture(new SetChargingProfileConfirmation(
                        answered.getAndIncrement() == 0 ? ChargingProfileStatus.Accepted
                                : ChargingProfileStatus.NotSupported)));

        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        handler.handleCommand(channel(CHANNEL_PAUSE), OnOffType.ON);
        verify(parent, times(2)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));

        handler.onChargerBooted();
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(10, Units.AMPERE));

        verify(parent, times(3)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aChargerThatLacksOnlyClearChargingProfileKeepsItsChargeLimit() {
        ready.set(true);
        when(parent.send(argThat(OcppConnectorReadinessTest::isClearChargingProfile)))
                .thenReturn(CompletableFuture.failedFuture(new CallErrorException("NotSupported", "no clear", null)));

        handler.handleCommand(channel(CHANNEL_CLEAR_LIMIT), OnOffType.ON);
        handler.handleCommand(channel(CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));

        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isClearChargingProfile));
        verify(parent, times(1)).send(argThat(OcppConnectorReadinessTest::isSetChargingProfile));
    }

    @Test
    void aHeldLimitReleasedBeforeTheUnitsAreKnownIsResentInWattsToAPowerOnlyCharger() {
        List<Request> sent = captureAcceptedSends();
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        ready.set(true);
        handler.onChargePointReady();
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.A,
                firstSchedule(sent).getChargingRateUnit());
        sent.clear();

        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Power"));
        handler.onCapabilitiesRead();

        ChargingSchedule schedule = firstSchedule(sent);
        org.junit.jupiter.api.Assertions.assertEquals(ChargingRateUnitType.W, schedule.getChargingRateUnit());
        org.junit.jupiter.api.Assertions.assertEquals(3680.0,
                schedule.getChargingSchedulePeriod()[0].getLimit().doubleValue());
    }

    @Test
    void aLimitAlreadyInAnAcceptedUnitIsNotResentWhenTheUnitsArrive() {
        List<Request> sent = captureAcceptedSends();
        ready.set(true);
        handler.handleCommand(new ChannelUID(CONN_UID, CHANNEL_CHARGE_LIMIT), new QuantityType<>(16, Units.AMPERE));
        sent.clear();

        when(parent.getCapabilities()).thenReturn(capsWithRateUnit("Current,Power"));
        handler.onCapabilitiesRead();

        org.junit.jupiter.api.Assertions.assertTrue(sent.isEmpty());
    }

    private void startTransaction(int id) {
        handler.onTransactionStarted(
                new StartTransactionRequest(1, "tag", 0, ZonedDateTime.parse("2026-12-24T10:00:00Z")), id,
                handler.outlet());
    }

    private void verifyStops(int times, int transactionId) {
        verify(parent, times(times)).send(argThat(request -> request instanceof RemoteStopTransactionRequest stop
                && stop.getTransactionId() == transactionId));
    }

    @Test
    void aStopGivenWhileTheChargerIsOfflineGoesOutOnceItIsBack() {
        answerStopsWith(RemoteStartStopStatus.Accepted);
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        verifyStops(0, 7);

        ready.set(true);
        handler.onChargePointReady();
        handler.onChargePointReady();

        verifyStops(1, 7);
    }

    @Test
    void aStopThatWasNeverSentDoesNotExpire() {
        handler.unansweredStopMillis = -1;
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);

        ready.set(true);
        handler.onChargePointReady();

        verifyStops(1, 7);
    }

    @Test
    void aStopThatWaitsDoesNotStopALaterTransaction() {
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        startTransaction(8);

        ready.set(true);
        handler.onChargePointReady();

        verify(parent, never()).send(argThat(RemoteStopTransactionRequest.class::isInstance));
    }

    @Test
    void aStartGivenAfterwardsWithdrawsAStopThatWaits() {
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.ON);

        ready.set(true);
        handler.onChargePointReady();

        verifyStops(0, 7);
    }

    @Test
    void aStopLostWithTheConnectionIsSentAgain() {
        failStops();
        startTransaction(7);
        ready.set(true);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        verifyStops(1, 7);

        handler.onChargePointReady();

        verifyStops(2, 7);
    }

    @Test
    void aStopLostLongAgoIsNotSentAgain() {
        failStops();
        handler.unansweredStopMillis = -1;
        startTransaction(7);
        ready.set(true);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);

        handler.onChargePointReady();

        verifyStops(1, 7);
    }

    @Test
    void aStopTheChargerRefusedIsSentAgainAndAnAcceptedOneIsNot() {
        answerStopsWith(RemoteStartStopStatus.Rejected);
        startTransaction(7);
        ready.set(true);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);

        answerStopsWith(RemoteStartStopStatus.Accepted);
        handler.onChargePointReady();
        handler.onChargePointReady();

        verifyStops(2, 7);
    }

    private void answerStopsWith(RemoteStartStopStatus status) {
        when(parent.send(argThat(RemoteStopTransactionRequest.class::isInstance)))
                .thenReturn(CompletableFuture.completedFuture(new RemoteStopTransactionConfirmation(status)));
    }

    @Test
    void aStopThatWaitsOutlivesAThingEdit() {
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        when(parent.recoverTransactionId(1)).thenReturn(7);
        handler.thingUpdated(handler.getThing());

        ready.set(true);
        handler.onChargePointReady();

        verifyStops(1, 7);
    }

    @Test
    void aStopThatNeverLeftTheQueueDoesNotExpire() {
        handler.unansweredStopMillis = -1;
        doReturn(CompletableFuture.failedFuture(new IllegalStateException("Charger charger disconnected")))
                .doAnswer(invocation -> parent.send((Request) invocation.getArgument(0))).when(parent)
                .send(argThat(RemoteStopTransactionRequest.class::isInstance), any());
        startTransaction(7);
        ready.set(true);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        verifyStops(0, 7);

        handler.onChargePointReady();

        verifyStops(1, 7);
    }

    @Test
    void aStopThatWaitsDoesNotFollowTheThingToAnotherServer() {
        startTransaction(7);
        handler.handleCommand(channel(CHANNEL_CHARGING), OnOffType.OFF);
        // Every server counts its own transactions, so the same number is another charge there.
        when(parent.getServerUID()).thenReturn(new ThingUID(THING_TYPE_SERVER, "other"));
        when(parent.recoverTransactionId(1)).thenReturn(7);
        handler.thingUpdated(handler.getThing());

        ready.set(true);
        handler.onChargePointReady();

        verifyStops(0, 7);
    }

    private void failStops() {
        when(parent.send(argThat(RemoteStopTransactionRequest.class::isInstance)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Charger charger disconnected")));
    }
}
