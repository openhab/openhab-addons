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
package org.openhab.binding.solarman.internal.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.solarman.internal.defmodel.ParameterItem;
import org.openhab.binding.solarman.internal.defmodel.Request;

/**
 * Verifies configured request boundaries and coherent, bounded splits of oversized reads.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class ModbusReadPlanTest {
    @Test
    void preservesConfiguredReadBoundaries() {
        var plan = ModbusReadPlan.normalize(List.of(new Request(3, 1000, 1119), new Request(3, 1120, 1130)),
                List.of(channel(1124, 1125)));
        assertEquals(List.of(List.of(3, 1000, 1119), List.of(3, 1120, 1130)), plan.stream()
                .map(request -> List.of(request.getMbFunctioncode(), request.getStart(), request.getEnd())).toList());
        assertTrue(plan.stream().anyMatch(request -> request.getStart() <= 1124 && request.getEnd() >= 1125));
    }

    @Test
    void splitsOnlyOversizedWindowsAndPreservesDifferentFunctions() {
        var plan = ModbusReadPlan.normalize(List.of(new Request(3, 0, 200), new Request(3, 100, 256),
                new Request(4, 0, 10), new Request(3, 500, 510)), List.of());
        assertEquals(List.of(List.of(3, 0, 124), List.of(3, 125, 200), List.of(3, 100, 224), List.of(3, 225, 256),
                List.of(4, 0, 10), List.of(3, 500, 510)), ranges(plan));
        assertTrue(plan.stream().allMatch(request -> request.getEnd() - request.getStart() < 125));
    }

    @Test
    void retainsConfiguredOrderAndExplicitOverlappingReads() {
        var plan = ModbusReadPlan.normalize(List.of(new Request(4, 20, 30), new Request(3, 100, 110),
                new Request(3, 105, 115), new Request(4, 20, 30)), List.of());
        assertEquals(List.of(List.of(4, 20, 30), List.of(3, 100, 110), List.of(3, 105, 115), List.of(4, 20, 30)),
                ranges(plan));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void movesSplitBeforeMultiRegisterChannelWithoutChangingItsWordOrder(boolean descending) {
        var pair = descending ? channel(1125, 1124) : channel(1124, 1125);
        var original = new Request(3, 1000, 1255);
        var plan = ModbusReadPlan.normalize(List.of(original), List.of(pair));
        assertEquals(List.of(List.of(3, 1000, 1123), List.of(3, 1124, 1248), List.of(3, 1249, 1255)), ranges(plan));
        assertEquals(descending ? List.of(1125, 1124) : List.of(1124, 1125), pair.getRegisters());
        assertEquals(1000, original.getStart());
        assertEquals(1255, original.getEnd());
    }

    @Test
    void rechecksEarlierSpansWhenMovingABoundary() {
        var plan = ModbusReadPlan.normalize(List.of(new Request(3, 1000, 1255)),
                List.of(channel(1122, 1124), channel(1124, 1125)));
        assertEquals(List.of(List.of(3, 1000, 1121), List.of(3, 1122, 1246), List.of(3, 1247, 1255)), ranges(plan));
    }

    @Test
    void rejectsChannelRangesThatCannotFitWithinTheProtocolLimit() {
        assertThrows(IllegalArgumentException.class,
                () -> ModbusReadPlan.normalize(List.of(new Request(3, 1000, 1200)), List.of(channel(1000, 1125))));
        assertThrows(IllegalArgumentException.class, () -> ModbusReadPlan.normalize(List.of(new Request(3, 1000, 1200)),
                List.of(channel(1000, 1100), channel(1100, 1200))));
    }

    @Test
    void rejectsInvalidAddressesAndAcceptsTheLastRegister() {
        for (var invalid : List.of(new Request(3, -1, 10), new Request(3, 10, 9), new Request(3, 0, 65536))) {
            assertThrows(IllegalArgumentException.class, () -> ModbusReadPlan.normalize(List.of(invalid), List.of()));
        }
        assertEquals(List.of(List.of(3, 65411, 65535), List.of(4, 65535, 65535)), ranges(ModbusReadPlan
                .normalize(List.of(new Request(3, 65411, 65535), new Request(4, 65535, 65535)), List.of())));
    }

    private static ParameterItem channel(Integer... registers) {
        ParameterItem item = new ParameterItem();
        item.setRegisters(List.of(registers));
        return item;
    }

    private static List<List<Integer>> ranges(List<Request> plan) {
        return plan.stream().map(request -> List.of(request.getMbFunctioncode(), request.getStart(), request.getEnd()))
                .toList();
    }
}
