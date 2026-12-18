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

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.sma.internal.SmaChannel.Detection;
import org.openhab.binding.sma.internal.SmaChannel.Register;
import org.openhab.binding.sma.internal.SmaThingTypes.ThingTypeInfo;

/**
 * The {@link SmaChannelDetector} decides which channels a device supports.
 * <p>
 * SMA devices return NaN – not a Modbus exception – for registers they do not support, and many registers are NaN
 * at night. The decision is therefore value based:
 * <ul>
 * <li>{@link Detection#PERMANENT} channels: the first candidate returning a valid value is selected; if none does,
 * the channel is removed.</li>
 * <li>{@link Detection#OPERATION} channels are decided the same way, but only while the inverter feeds in. Otherwise
 * they stay pending: the first candidate without exception is read and the decision is repeated later.</li>
 * <li>If a group indicator (battery state of charge, grid draw counter) is not valid, its whole group is removed.</li>
 * <li>Some devices return 0 instead of NaN for registers outside their list. For lifetime counters
 * ({@link SmaChannel#isCounter()}) 0 therefore counts as not supported.</li>
 * <li>A configured number of MPP trackers removes the DC groups beyond it.</li>
 * </ul>
 * Each register is read on its own and a communication failure aborts the detection (it is retried), so only an
 * answer of the device itself removes a channel. Values that are NaN while the inverter is idle are deferred instead
 * of removed. A single NaN is no proof that a register is unsupported: channels removed without a definite answer are
 * listed in {@link Decision#recheck()} and read once more later. Only a Modbus exception or the configured number of
 * MPP trackers removes a channel at once.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
final class SmaChannelDetector {

    /** Result of reading one candidate register on its own. */
    public enum ProbeResult {
        /** Valid value other than 0. */
        VALUE,
        /** Valid value 0: supported, except for lifetime counters. */
        ZERO,
        NAN,
        EXCEPTION
    }

    /**
     * Result of the detection.
     *
     * @param selected channels to create with the register to read (active and pending)
     * @param pending channels whose decision waits for the inverter to feed in
     * @param removed channels the device does not support
     * @param recheck removed channels without a definite answer, to be read once more: all candidates NaN (or 0 for
     *            a lifetime counter), or member of a group whose indicator is such a channel
     */
    public record Decision(Map<SmaChannel, Register> selected, Set<SmaChannel> pending, Set<SmaChannel> removed,
            Set<SmaChannel> recheck) {

        /** Channels decided as supported. */
        public Set<SmaChannel> active() {
            Set<SmaChannel> active = selected.isEmpty() ? EnumSet.noneOf(SmaChannel.class)
                    : EnumSet.copyOf(selected.keySet());
            active.removeAll(pending);
            return active;
        }
    }

    private static final List<String> DC_GROUPS = List.of("dc-a", "dc-b", "dc-c", "dc-d", "dc-e", "dc-f");

    private SmaChannelDetector() {
        // static helpers only
    }

    /** All channels declared by a thing type, in catalog order. */
    public static List<SmaChannel> declaredChannels(String thingTypeId) {
        ThingTypeInfo info = SmaThingTypes.THING_TYPES.get(thingTypeId);
        if (info == null) {
            return List.of();
        }
        return Arrays.stream(SmaChannel.values()).filter(c -> info.groups().contains(c.getGroupId())).toList();
    }

    /**
     * Whether the inverter is feeding in: grid relay closed and active power valid.
     *
     * @param gridRelay decoded grid relay status (register 30217), empty for NaN
     * @param activePowerValid whether the active power (30775) returned a valid value
     */
    public static boolean isInOperation(Optional<BigDecimal> gridRelay, boolean activePowerValid) {
        return activePowerValid
                && gridRelay.filter(v -> v.intValue() == SmaBindingConstants.GRID_RELAY_CLOSED).isPresent();
    }

    /**
     * Decides the channels.
     *
     * @param declared channels to decide (all channels of the thing type, or the pending ones later)
     * @param probes result per register address; addresses without result count as exception
     * @param inOperation whether the inverter feeds in (see {@link #isInOperation})
     * @param mppTrackers configured number of DC inputs, 0 for automatic
     */
    public static Decision decide(Collection<SmaChannel> declared, Map<Integer, ProbeResult> probes,
            boolean inOperation, int mppTrackers) {
        Map<SmaChannel, Register> selected = new EnumMap<>(SmaChannel.class);
        Set<SmaChannel> pending = EnumSet.noneOf(SmaChannel.class);
        Set<SmaChannel> removed = EnumSet.noneOf(SmaChannel.class);
        Set<SmaChannel> recheck = EnumSet.noneOf(SmaChannel.class);

        for (SmaChannel channel : declared) {
            int dcIndex = DC_GROUPS.indexOf(channel.getGroupId());
            if (mppTrackers > 0 && dcIndex >= mppTrackers) {
                removed.add(channel);
                continue;
            }
            @Nullable
            Register valid = null;
            @Nullable
            Register withoutException = null;
            for (Register candidate : channel.getCandidates()) {
                ProbeResult result = probes.getOrDefault(candidate.address(), ProbeResult.EXCEPTION);
                if (result == ProbeResult.ZERO) {
                    result = channel.isCounter() ? ProbeResult.NAN : ProbeResult.VALUE;
                }
                if (result == ProbeResult.VALUE) {
                    valid = candidate;
                    break;
                }
                if (result == ProbeResult.NAN && withoutException == null) {
                    withoutException = candidate;
                }
            }
            if (valid != null) {
                selected.put(channel, valid);
            } else if (channel.getDetection() == Detection.OPERATION && !inOperation && withoutException != null) {
                selected.put(channel, withoutException);
                pending.add(channel);
            } else {
                removed.add(channel);
                if (withoutException != null) {
                    recheck.add(channel);
                }
            }
        }

        for (SmaChannel indicator : declared) {
            if (indicator.isIndicator() && (removed.contains(indicator) || pending.contains(indicator))) {
                boolean undecided = recheck.contains(indicator);
                for (SmaChannel channel : declared) {
                    if (channel.getGroupId().equals(indicator.getGroupId())) {
                        selected.remove(channel);
                        pending.remove(channel);
                        removed.add(channel);
                        if (undecided) {
                            recheck.add(channel);
                        } else {
                            recheck.remove(channel);
                        }
                    }
                }
            }
        }
        return new Decision(Collections.unmodifiableMap(selected), Collections.unmodifiableSet(pending),
                Collections.unmodifiableSet(removed), Collections.unmodifiableSet(recheck));
    }
}
