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
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
        when(fixture.api.getDeviceList()).thenReturn(DeviceHandlerFixture.deviceList(true));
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
        runDuringDeviceDataRequest(() -> fixture.sendStatus(false));

        fixture.connect();

        assertState(ThingStatus.OFFLINE, false);
    }

    @Test
    void disposalSupersedesPendingRequest() throws Exception {
        runDuringDeviceDataRequest(() -> fixture.handler.dispose());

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
            runInOtherThread(() -> fixture.sendStatus(true));
            return DeviceHandlerFixture.deviceList(false);
        });

        fixture.connect();

        assertState(ThingStatus.ONLINE, true);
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
    void signalStrengthIsReportedInDecibelMilliwatts() {
        fixture.sendQuota("moduleWifiRssi", -57);

        assertEquals(List.of(new QuantityType<>(-57.0, Units.DECIBEL_MILLIWATTS)),
                fixture.getStates("status#wifi-rssi"));
    }

    private void assertState(ThingStatus status, boolean watchdogActive) {
        assertEquals(status, fixture.getStatus());
        assertEquals(watchdogActive, fixture.isWatchdogActive());
    }

    private void runDuringDeviceDataRequest(Runnable action) throws Exception {
        when(fixture.api.getDeviceData(any())).thenAnswer(i -> {
            runInOtherThread(action);
            return null;
        });
    }

    /** Fails instead of blocking if the action has to wait for a lock held by the calling thread. */
    private static void runInOtherThread(Runnable action) throws Exception {
        CompletableFuture.runAsync(action).get(10, TimeUnit.SECONDS);
    }
}
