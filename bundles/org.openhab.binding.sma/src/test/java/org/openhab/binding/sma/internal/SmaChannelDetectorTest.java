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
package org.openhab.binding.sma.internal;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.sma.internal.SmaChannel.*;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.sma.internal.SmaChannelDetector.Decision;
import org.openhab.binding.sma.internal.SmaChannelDetector.ProbeResult;

/**
 * Tests for {@link SmaChannelDetector} with the probe results of two real devices.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
class SmaChannelDetectorTest {

    private static final Set<SmaChannel> DC_C_TO_F = EnumSet.of(DC_C_CURRENT, DC_C_VOLTAGE, DC_C_POWER, DC_D_CURRENT,
            DC_D_VOLTAGE, DC_D_POWER, DC_E_CURRENT, DC_E_VOLTAGE, DC_E_POWER, DC_F_CURRENT, DC_F_VOLTAGE, DC_F_POWER);

    private static Decision decide(String thingType, Map<Integer, ProbeResult> probes, boolean inOperation,
            int mppTrackers) {
        return SmaChannelDetector.decide(SmaChannelDetector.declaredChannels(thingType), probes, inOperation,
                mppTrackers);
    }

    @Test
    void declaredChannelsFollowThingType() {
        assertEquals(92, SmaChannelDetector.declaredChannels("hybrid-inverter").size());
        assertEquals(77, SmaChannelDetector.declaredChannels("inverter").size());
        assertTrue(SmaChannelDetector.declaredChannels("battery-inverter").stream()
                .noneMatch(c -> c.getGroupId().startsWith("dc-")));
        assertTrue(SmaChannelDetector.declaredChannels("unknown").isEmpty());
    }

    @Test
    void hybridInverterInOperation() {
        Decision d = decide("hybrid-inverter", SmaProbeFixtures.STP_SE, true, 0);

        assertEquals(77, d.active().size());
        assertTrue(d.pending().isEmpty());
        Set<SmaChannel> expectedRemoved = EnumSet.copyOf(DC_C_TO_F);
        expectedRemoved.add(STATUS_DERATING_REASON);
        expectedRemoved.add(ENERGY_FEED_IN_TIME);
        expectedRemoved.add(ENERGY_OPERATING_TIME); // 0 instead of NaN, not in the device's register list
        assertEquals(expectedRemoved, d.removed());
        assertEquals(31497, requireNonNull(d.selected().get(AC_REACTIVE_POWER)).address());
        assertEquals(30513, requireNonNull(d.selected().get(ENERGY_TOTAL_YIELD)).address());
        assertEquals(30953, requireNonNull(d.selected().get(DIAGNOSTICS_INTERNAL_TEMPERATURE)).address());
        assertTrue(d.active().contains(BATTERY_STATE_OF_CHARGE));
        assertTrue(d.active().containsAll(EnumSet.of(BATTERY_BMS_CHARGED_ENERGY, BATTERY_BMS_DISCHARGED_ENERGY)));
        assertTrue(d.active().contains(METER_GRID_DRAW_POWER));
    }

    @Test
    void pvInverterInOperation() {
        Decision d = decide("inverter", SmaProbeFixtures.STP_3AV, true, 0);

        assertEquals(44, d.active().size());
        assertTrue(d.pending().isEmpty());
        Set<SmaChannel> expectedRemoved = EnumSet.copyOf(DC_C_TO_F);
        expectedRemoved.addAll(EnumSet.of(STATUS_RUN_STATUS));
        // no energy meter: the indicator removes the whole group
        java.util.Arrays.stream(SmaChannel.values()).filter(c -> "meter".equals(c.getGroupId()))
                .forEach(expectedRemoved::add);
        assertEquals(expectedRemoved, d.removed());
        // 31497 is listed for this device but NaN, the old address 30805 delivers the value
        assertEquals(30805, requireNonNull(d.selected().get(AC_REACTIVE_POWER)).address());
    }

    @Test
    void notInOperationKeepsOperationChannelsPending() {
        Decision d = decide("inverter", SmaProbeFixtures.STP_3AV, false, 0);

        Set<SmaChannel> expectedPending = EnumSet.copyOf(DC_C_TO_F);
        expectedPending.add(STATUS_RUN_STATUS); // only valid while feeding in, like the operating status
        assertEquals(44, d.active().size());
        assertEquals(expectedPending, d.pending());
        assertEquals(20, d.removed().size(), "the meter group: 4 + 16 new channels (group removed)");
        assertEquals(57, d.selected().size(), "pending channels are created and read");

        Decision hybrid = decide("hybrid-inverter", SmaProbeFixtures.STP_SE, false, 0);
        assertEquals(13, hybrid.pending().size());
        assertTrue(hybrid.pending().contains(STATUS_DERATING_REASON));
        assertEquals(EnumSet.of(ENERGY_FEED_IN_TIME, ENERGY_OPERATING_TIME), hybrid.removed());
    }

    @Test
    void pendingChannelsAreDecidedLater() {
        Decision night = decide("inverter", SmaProbeFixtures.STP_3AV, false, 0);
        Decision day = SmaChannelDetector.decide(night.pending(), SmaProbeFixtures.STP_3AV, true, 0);

        assertTrue(day.selected().isEmpty());
        Set<SmaChannel> expectedRemoved = EnumSet.copyOf(DC_C_TO_F);
        expectedRemoved.add(STATUS_RUN_STATUS);
        assertEquals(expectedRemoved, day.removed());
    }

    @Test
    void runStatusWaitsForOperation() {
        Map<Integer, ProbeResult> beforeFeedIn = new HashMap<>(SmaProbeFixtures.STP_SE);
        beforeFeedIn.put(33003, ProbeResult.NAN); // hybrid inverter not running yet, battery empty
        Decision start = decide("hybrid-inverter", beforeFeedIn, false, 0);

        assertTrue(start.pending().contains(STATUS_RUN_STATUS));
        assertFalse(start.removed().contains(STATUS_RUN_STATUS));

        Decision feedingIn = SmaChannelDetector.decide(start.pending(), SmaProbeFixtures.STP_SE, true, 0);
        assertTrue(feedingIn.selected().containsKey(STATUS_RUN_STATUS));
    }

    @Test
    void indicatorRemovesGroup() {
        Map<Integer, ProbeResult> probes = new java.util.HashMap<>(SmaProbeFixtures.STP_SE);
        probes.put(30845, ProbeResult.NAN); // battery state of charge
        Decision d = decide("hybrid-inverter", probes, true, 0);

        assertTrue(d.active().stream().noneMatch(c -> "battery".equals(c.getGroupId())));
        assertTrue(d.removed().contains(BATTERY_CHARGE_POWER));
    }

    @Test
    void mppTrackersLimitDcGroups() {
        Decision d = decide("hybrid-inverter", SmaProbeFixtures.STP_SE, true, 1);

        assertTrue(d.active().contains(DC_A_POWER));
        assertTrue(d.removed().contains(DC_B_POWER));
        assertEquals(74, d.active().size());
    }

    @Test
    void channelsWithoutDefiniteAnswerAreRechecked() {
        Map<Integer, ProbeResult> probes = new HashMap<>(SmaProbeFixtures.STP_3AV);
        probes.put(33003, ProbeResult.EXCEPTION); // run status: the device rejects the register
        Decision d = decide("inverter", probes, true, 0);

        assertTrue(d.recheck().containsAll(DC_C_TO_F), "NaN in operation");
        assertTrue(d.recheck().contains(METER_GRID_DRAW_POWER), "group of a NaN indicator");
        assertFalse(d.recheck().contains(STATUS_RUN_STATUS), "an exception is a definite answer");
        assertTrue(d.removed().containsAll(d.recheck()));
    }

    @Test
    void configuredMppTrackersAreNotRechecked() {
        Decision d = decide("hybrid-inverter", SmaProbeFixtures.STP_SE, true, 1);

        assertTrue(d.removed().contains(DC_B_POWER));
        assertFalse(d.recheck().contains(DC_B_POWER));
    }

    @Test
    void pvInverterWithEnergyMeterKeepsMeterGroup() {
        // a PV inverter can use an energy meter too, e.g. for feed-in limitation
        Map<Integer, ProbeResult> probes = new java.util.HashMap<>(SmaProbeFixtures.STP_3AV);
        for (SmaChannel channel : SmaChannel.values()) {
            if ("meter".equals(channel.getGroupId())) {
                channel.getCandidates().forEach(r -> probes.put(r.address(), ProbeResult.VALUE));
            }
        }
        Decision d = decide("inverter", probes, true, 0);

        assertTrue(d.active().containsAll(EnumSet.of(METER_GRID_DRAW_POWER, METER_GRID_DRAW_ENERGY,
                METER_GRID_FREQUENCY, METER_GRID_POWER_FACTOR, METER_GRID_VOLTAGE_L3, METER_GRID_FEED_IN_POWER_L3)));
        assertEquals(64, d.active().size(), "44 + 20 meter channels");
    }

    @Test
    void zeroRemovesCountersOnly() {
        Map<Integer, ProbeResult> probes = new java.util.HashMap<>(SmaProbeFixtures.STP_3AV);
        probes.put(30521, ProbeResult.ZERO); // operating time
        probes.put(30805, ProbeResult.ZERO); // reactive power (31497 is NaN on this device)
        probes.put(30775, ProbeResult.ZERO); // active power
        Decision d = decide("inverter", probes, true, 0);

        assertTrue(d.removed().contains(ENERGY_OPERATING_TIME), "a running device never reports operating time 0");
        assertTrue(d.active().contains(AC_REACTIVE_POWER));
        assertTrue(d.active().contains(AC_ACTIVE_POWER));
        assertTrue(d.active().contains(ENERGY_FEED_IN_TIME));
        assertEquals(43, d.active().size());
    }

    @Test
    void onlyLifetimeCountersAreCounters() {
        assertEquals(EnumSet.of(ENERGY_OPERATING_TIME, ENERGY_FEED_IN_TIME, ENERGY_PV_TOTAL_YIELD),
                EnumSet.copyOf(java.util.Arrays.stream(SmaChannel.values()).filter(SmaChannel::isCounter).toList()));
    }

    @Test
    void missingProbeCountsAsException() {
        Decision d = SmaChannelDetector.decide(EnumSet.of(AC_ACTIVE_POWER), Map.of(), false, 0);

        assertEquals(EnumSet.of(AC_ACTIVE_POWER), d.removed());
    }

    @Test
    void operationNeedsClosedRelayAndValidPower() {
        assertTrue(SmaChannelDetector.isInOperation(Optional.of(new BigDecimal(51)), true));
        assertFalse(SmaChannelDetector.isInOperation(Optional.of(new BigDecimal(311)), true));
        assertFalse(SmaChannelDetector.isInOperation(Optional.empty(), true));
        assertFalse(SmaChannelDetector.isInOperation(Optional.of(new BigDecimal(51)), false));
    }
}
