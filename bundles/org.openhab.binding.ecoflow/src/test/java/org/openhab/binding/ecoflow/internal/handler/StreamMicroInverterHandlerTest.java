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
package org.openhab.binding.ecoflow.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.ecoflow.internal.api.EcoflowApiException;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ThingStatus;

/**
 * Tests the status handling of the {@link StreamMicroInverterHandler}, which is the only device that is brought online
 * by quota messages.
 *
 * @author Thomas Foks - Initial contribution
 */
@NonNullByDefault
class StreamMicroInverterHandlerTest {
    private DeviceHandlerFixture<StreamMicroInverterHandler> fixture = new DeviceHandlerFixture<>(
            StreamMicroInverterHandler::new);

    @BeforeEach
    void setUp() throws Exception {
        setUpDeviceList();
    }

    @Test
    void goesOnlineWithoutQuotaData() {
        fixture.connect();

        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void quotaMessageRestartsWatchdogAfterOffline() {
        fixture.connect();
        fixture.sendStatus(false);
        assertState(ThingStatus.OFFLINE, false);

        fixture.sendQuota("powGetPv", 5);

        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void offlineMessageSupersedesPendingRequest() throws Exception {
        fixture.answerDeviceDataRequest(null, () -> fixture.sendStatus(false));

        fixture.connect();

        assertState(ThingStatus.OFFLINE, false);
    }

    @Test
    void disposalSupersedesPendingRequest() throws Exception {
        fixture.answerDeviceDataRequest(null, () -> fixture.handler.dispose());

        fixture.connect();

        assertState(ThingStatus.UNKNOWN, false);
    }

    @Test
    void quotaMessageIsIgnoredAfterDisposal() {
        fixture.handler.dispose();

        fixture.sendQuota("powGetPv", 5);

        assertState(ThingStatus.UNKNOWN, false);
    }

    @Test
    void onlineMessageSupersedesOutdatedDeviceList() throws Exception {
        when(fixture.api.getDeviceList()).thenAnswer(i -> {
            DeviceHandlerFixture.runInOtherThread(() -> fixture.sendStatus(true));
            return DeviceHandlerFixture.deviceList(false);
        });

        fixture.connect();

        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void quotaMessageSupersedesPendingOfflineResult() throws Exception {
        fixture.connect();
        when(fixture.api.getDeviceList()).thenAnswer(i -> {
            DeviceHandlerFixture.runInOtherThread(() -> fixture.sendQuota("powGetPv", 5));
            return DeviceHandlerFixture.deviceList(false);
        });

        fixture.refresh();

        assertState(ThingStatus.ONLINE, true);
        assertEquals(List.of(new QuantityType<>(5.0, Units.WATT)), fixture.getStates("pv-input#power"));
    }

    @Test
    void failedRequestAfterOnlineMessageIsRetried() throws Exception {
        when(fixture.api.getDeviceData(any())).thenThrow(new EcoflowApiException(new Exception("test")))
                .thenReturn(null);
        fixture.sendStatus(true);
        assertState(ThingStatus.UNKNOWN, false);

        fixture.connect();

        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void bridgeOfflineSupersedesPendingRequest() throws Exception {
        fixture.answerDeviceDataRequest(null, () -> fixture.setBridgeStatus(ThingStatus.OFFLINE));

        fixture.connect();

        assertState(ThingStatus.OFFLINE, false);
    }

    @Test
    void quotaMessageIsNoOnlineProofWhileBridgeIsOffline() {
        fixture.connect();
        fixture.setBridgeStatus(ThingStatus.OFFLINE);
        assertState(ThingStatus.OFFLINE, false);

        fixture.sendQuota("powGetPv", 5);

        assertState(ThingStatus.OFFLINE, false);
    }

    @Test
    void recoversAfterBridgeWasOffline() {
        fixture.connect();
        fixture.setBridgeStatus(ThingStatus.OFFLINE);

        fixture.setBridgeStatus(ThingStatus.ONLINE);
        assertState(ThingStatus.UNKNOWN, false);
        fixture.connect();

        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void stalledMessagesTriggerResubscription() throws Exception {
        useHandlerWithExpiredMessages();
        fixture.connect();

        fixture.runWatchdogCheck(0);

        verify(fixture.apiHandler).resubscribeToDevice(DeviceHandlerFixture.SERIAL);
        assertState(ThingStatus.ONLINE, false);
        fixture.connect();
        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void outdatedWatchdogCheckDoesNotAffectNewWatchdog() throws Exception {
        useHandlerWithExpiredMessages();
        fixture.connect();
        fixture.sendStatus(false);
        fixture.sendQuota("powGetPv", 5);

        fixture.runWatchdogCheck(0);

        verify(fixture.apiHandler, never()).resubscribeToDevice(any());
        assertState(ThingStatus.ONLINE, true);
    }

    @Test
    void signalStrengthIsReportedInDecibelMilliwatts() {
        fixture.sendQuota("moduleWifiRssi", -57);

        assertEquals(List.of(new QuantityType<>(-57.0, Units.DECIBEL_MILLIWATTS)),
                fixture.getStates("status#wifi-rssi"));
    }

    private void setUpDeviceList() throws Exception {
        when(fixture.api.getDeviceList()).thenReturn(DeviceHandlerFixture.deviceList(true));
    }

    private void useHandlerWithExpiredMessages() throws Exception {
        fixture = new DeviceHandlerFixture<>(thing -> new StreamMicroInverterHandler(thing) {
            @Override
            protected int getMqttMessageTimeoutSeconds() {
                return -1;
            }
        });
        setUpDeviceList();
    }

    private void assertState(ThingStatus status, boolean watchdogActive) {
        assertEquals(status, fixture.getStatus());
        assertEquals(watchdogActive, fixture.isWatchdogActive());
    }
}
