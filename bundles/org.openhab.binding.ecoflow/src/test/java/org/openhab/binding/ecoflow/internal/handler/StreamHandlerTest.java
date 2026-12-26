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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;

/**
 * Tests the operating mode handling of the {@link StreamHandler}.
 *
 * @author Thomas Foks - Initial contribution
 */
@NonNullByDefault
class StreamHandlerTest {
    private static final String CHANNEL_OPERATING_MODE = "status#operating-mode";
    private static final String SELF_POWERED = "energyStrategyOperateMode.operateSelfPoweredOpen";
    private static final String AI_SCHEDULE = "energyStrategyOperateMode.operateIntelligentScheduleModeOpen";

    private DeviceHandlerFixture<StreamHandler> fixture = new DeviceHandlerFixture<>(
            thing -> new StreamHandler(thing, 2));

    @BeforeEach
    void setUp() throws Exception {
        when(fixture.api.getDeviceList()).thenReturn(DeviceHandlerFixture.deviceList(true));
        fixture.connect();
    }

    @Test
    void operatingModeIsBuiltFromIncrementalUpdates() {
        fixture.sendQuota(SELF_POWERED, true);
        fixture.sendQuota(SELF_POWERED, false);
        fixture.sendQuota(AI_SCHEDULE, true);
        fixture.sendQuota("powGetPvSum", 5);

        assertModes(new StringType("self-powered"), UnDefType.UNDEF, new StringType("ai-schedule"));
    }

    @Test
    void activatedModeDeactivatesCachedMode() {
        fixture.sendQuota(SELF_POWERED, true);
        fixture.sendQuota(AI_SCHEDULE, true);
        fixture.sendQuota(SELF_POWERED, true);

        assertModes(new StringType("self-powered"), new StringType("ai-schedule"), new StringType("self-powered"));
    }

    @Test
    void operatingModeIsResetWhenGoingOffline() {
        fixture.sendQuota(SELF_POWERED, true);
        fixture.sendStatus(false);
        fixture.sendQuota(AI_SCHEDULE, false);

        assertModes(new StringType("self-powered"), UnDefType.UNDEF);
    }

    @Test
    void operatingModeIsResetOnNewSubscription() {
        fixture.sendQuota(SELF_POWERED, true);
        fixture.connect();
        fixture.sendQuota(AI_SCHEDULE, false);

        assertModes(new StringType("self-powered"), UnDefType.UNDEF);
    }

    @Test
    void snapshotDoesNotOverwriteNewerValues() throws Exception {
        fixture.answerDeviceDataRequest("{\"powGetPvSum\":1,\"powGetSysLoad\":2}",
                () -> fixture.sendQuota("powGetPvSum", 5));

        fixture.connect();

        assertEquals(List.of(new QuantityType<>(5.0, Units.WATT)), fixture.getStates("pv-input#power"));
        assertEquals(List.of(new QuantityType<>(2.0, Units.WATT)), fixture.getStates("status#load-power"));
    }

    @Test
    void snapshotOverwritesOlderValues() throws Exception {
        fixture.sendQuota("powGetPvSum", 5);
        fixture.answerDeviceDataRequest("{\"powGetPvSum\":1}", () -> {
        });

        fixture.connect();

        assertEquals(List.of(new QuantityType<>(5.0, Units.WATT), new QuantityType<>(1.0, Units.WATT)),
                fixture.getStates("pv-input#power"));
    }

    @Test
    void snapshotDoesNotOverwriteNewerOperatingMode() throws Exception {
        fixture.sendQuota(SELF_POWERED, true);
        fixture.answerDeviceDataRequest("{\"" + SELF_POWERED + "\":true,\"" + AI_SCHEDULE + "\":false}",
                () -> fixture.sendQuota(AI_SCHEDULE, true));

        fixture.refresh();

        assertModes(new StringType("self-powered"), new StringType("ai-schedule"));
    }

    @Test
    void olderRefreshDoesNotOverwriteNewerRefresh() throws Exception {
        when(fixture.api.getDeviceData(any())).thenAnswer(i -> {
            DeviceHandlerFixture.runInOtherThread(fixture::refresh);
            return DeviceHandlerFixture.json("{\"powGetPvSum\":1}");
        }).thenReturn(DeviceHandlerFixture.json("{\"powGetPvSum\":2}"));

        fixture.refresh();

        assertEquals(List.of(new QuantityType<>(2.0, Units.WATT)), fixture.getStates("pv-input#power"));
    }

    @Test
    void onlyKnownOperatingModesAreSent() {
        assertEquals("{\"operateSelfPoweredOpen\":true}", convertMode("self-powered"));
        assertEquals("{\"operateIntelligentScheduleModeOpen\":true}", convertMode("ai-schedule"));
        assertTrue(fixture.handler.convertCommand(CHANNEL_OPERATING_MODE, new StringType("ai_schedule")).isEmpty());
    }

    private String convertMode(String mode) {
        JsonObject request = fixture.handler.convertCommand(CHANNEL_OPERATING_MODE, new StringType(mode)).orElseThrow();
        return request.getAsJsonObject("params").get("cfgEnergyStrategyOperateMode").toString();
    }

    private void assertModes(State... expected) {
        assertEquals(List.of(expected), fixture.getStates(CHANNEL_OPERATING_MODE));
    }
}
