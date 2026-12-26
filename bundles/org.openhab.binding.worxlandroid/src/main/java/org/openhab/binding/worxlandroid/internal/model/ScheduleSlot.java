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
package org.openhab.binding.worxlandroid.internal.model;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Immutable representation of a single scheduled mowing slot.
 *
 * @param dayIndex Positec day index ({@code 0 = Sunday .. 6 = Saturday})
 * @param slotIndex 0-based slot index within the day ({@code 0 = primary, 1 = secondary, ...})
 * @param startTime local start time ({@code HH:mm})
 * @param durationMinutes base duration in minutes
 * @param edgecut whether border/edge cutting is enabled for this slot
 * @param zoneIds optional Protocol 1 zone IDs targeted by this slot
 * @param enabled whether this slot is enabled
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record ScheduleSlot(int dayIndex, int slotIndex, LocalTime startTime, int durationMinutes, boolean edgecut,
        List<Integer> zoneIds, boolean enabled) {

    public ScheduleSlot {
        zoneIds = List.copyOf(zoneIds);
    }

    public boolean isActive() {
        return enabled && durationMinutes > 0;
    }

    /**
     * Computes effective mowing duration adjusted by the Protocol 0 time extension percentage ({@code -100..100}).
     */
    public int getEffectiveDuration(int timeExtensionPercent) {
        if (!isActive() || timeExtensionPercent <= -100) {
            return 0;
        }
        return Math.max(0, (int) Math.round(durationMinutes * (1.0 + timeExtensionPercent / 100.0)));
    }

    public DayOfWeek getDayOfWeek() {
        return dayIndex == 0 ? DayOfWeek.SUNDAY : DayOfWeek.of(dayIndex);
    }

    public ScheduleSlot withEnabled(boolean newEnabled) {
        return new ScheduleSlot(dayIndex, slotIndex, startTime, durationMinutes, edgecut, zoneIds, newEnabled);
    }

    public ScheduleSlot withStartTime(LocalTime newStartTime) {
        return new ScheduleSlot(dayIndex, slotIndex, newStartTime, durationMinutes, edgecut, zoneIds, enabled);
    }

    public ScheduleSlot withDuration(int newDuration) {
        int clamped = Math.max(0, newDuration);
        return new ScheduleSlot(dayIndex, slotIndex, startTime, clamped, edgecut, zoneIds, clamped > 0 && enabled);
    }

    public ScheduleSlot withEdgecut(boolean newEdgecut) {
        return new ScheduleSlot(dayIndex, slotIndex, startTime, durationMinutes, newEdgecut, zoneIds, enabled);
    }
}
