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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonObject;

/**
 * Immutable normalized schedule state supporting both Protocol 0 ({@code d}/{@code dd}) and
 * Protocol 1 ({@code slots}) mowers.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record ScheduleModel(int protocol, boolean enabled, boolean partyMode, int timeExtension,
        List<ScheduleSlot> slots, boolean oneTimeEdgecut, int oneTimeDuration, @Nullable JsonObject rawSc) {

    public static final ScheduleModel EMPTY = new ScheduleModel(0, true, false, 0, List.of(), false, 0, null);

    public ScheduleModel {
        slots = List.copyOf(slots);
    }

    public Optional<ScheduleSlot> getSlot(int dayIndex, int slotIndex) {
        for (ScheduleSlot slot : slots) {
            if (slot.dayIndex() == dayIndex && slot.slotIndex() == slotIndex) {
                return Optional.of(slot);
            }
        }
        return Optional.empty();
    }

    public ScheduleModel withUpdatedSlot(ScheduleSlot updated) {
        List<ScheduleSlot> next = new ArrayList<>(slots.size() + 1);
        boolean replaced = false;
        for (ScheduleSlot slot : slots) {
            if (slot.dayIndex() == updated.dayIndex() && slot.slotIndex() == updated.slotIndex()) {
                next.add(updated);
                replaced = true;
            } else {
                next.add(slot);
            }
        }
        if (!replaced) {
            next.add(updated);
        }
        return new ScheduleModel(protocol, enabled, partyMode, timeExtension, next, oneTimeEdgecut, oneTimeDuration,
                rawSc);
    }

    public ScheduleModel withTimeExtension(int newExtension) {
        int clamped = Math.max(-100, Math.min(100, newExtension));
        return new ScheduleModel(protocol, clamped != -100, partyMode, clamped, slots, oneTimeEdgecut, oneTimeDuration,
                rawSc);
    }

    public ScheduleModel withEnabled(boolean newEnabled) {
        return new ScheduleModel(protocol, newEnabled, !newEnabled && protocol != 0 ? true : partyMode, timeExtension,
                slots, oneTimeEdgecut, oneTimeDuration, rawSc);
    }
}
