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

/**
 * Immutable multi-zone state for both Protocol 0 ({@code mz}/{@code mzv}/{@code lz}) and
 * Protocol 1 ({@code rtk.zs}/{@code cut.z}) mowers.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record ZoneState(List<Integer> startingPoints, List<Integer> allocations, int lastZoneIndex,
        List<Integer> rtkZoneIds, @Nullable Integer currentZoneId) {

    public static final int P0_ZONE_COUNT = 4;
    public static final int P0_ALLOCATION_COUNT = 10;
    public static final ZoneState EMPTY = new ZoneState(List.of(), List.of(), -1, List.of(), null);

    public ZoneState {
        startingPoints = List.copyOf(startingPoints);
        allocations = List.copyOf(allocations);
        rtkZoneIds = List.copyOf(rtkZoneIds);
    }

    public boolean isMultiZoneEnabled() {
        for (int meter : startingPoints) {
            if (meter > 0) {
                return true;
            }
        }
        return !rtkZoneIds.isEmpty();
    }

    /**
     * Safely resolves the active/last zone number ({@code 0..3} for P0, or RTK zone ID for P1).
     */
    public Optional<Integer> getCurrentZone() {
        Integer currentId = currentZoneId;
        if (currentId != null) {
            return Optional.of(currentId);
        }
        if (lastZoneIndex >= 0 && lastZoneIndex < allocations.size()) {
            return Optional.of(allocations.get(lastZoneIndex));
        }
        return Optional.empty();
    }

    public List<Integer> withUpdatedStartingPoint(int zoneIndex, int meters) {
        List<Integer> next = new ArrayList<>(P0_ZONE_COUNT);
        for (int i = 0; i < P0_ZONE_COUNT; i++) {
            int current = i < startingPoints.size() ? startingPoints.get(i) : 0;
            next.add(i == zoneIndex ? Math.max(0, meters) : current);
        }
        return List.copyOf(next);
    }

    public List<Integer> withUpdatedAllocation(int allocationIndex, int zone) {
        List<Integer> next = new ArrayList<>(P0_ALLOCATION_COUNT);
        for (int i = 0; i < P0_ALLOCATION_COUNT; i++) {
            int current = i < allocations.size() ? allocations.get(i) : 0;
            next.add(i == allocationIndex ? Math.max(0, Math.min(P0_ZONE_COUNT - 1, zone)) : current);
        }
        return List.copyOf(next);
    }

    /**
     * Rotates the 10-element {@code mzv} allocation array so {@code targetZone} becomes the next zone,
     * matching {@code pyworxcloud.setzone()}.
     */
    public Optional<List<Integer>> rotateAllocationsForZone(int targetZone) {
        if (targetZone < 0 || targetZone >= startingPoints.size() || startingPoints.get(targetZone) <= 0) {
            return Optional.empty();
        }
        if (allocations.isEmpty()) {
            return Optional.empty();
        }
        int startIndex = allocations.indexOf(targetZone);
        if (startIndex < 0) {
            return Optional.empty();
        }
        int size = allocations.size();
        int currentIdx = lastZoneIndex >= 0 && lastZoneIndex < size ? lastZoneIndex : 0;
        int shift = (startIndex - currentIdx + size) % size;
        List<Integer> rotated = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            rotated.add(allocations.get((i + shift) % size));
        }
        return Optional.of(List.copyOf(rotated));
    }
}
