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
package org.openhab.binding.modbus.generic.internal;

import static org.openhab.core.io.transport.modbus.ModbusConstants.MAX_REGISTERS_READ_COUNT;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Derives the read requests ("blocks") from the channels.
 * <ol>
 * <li>Channels with a {@code block} name are always read together, one request per name unless they span more than one
 * request can hold.</li>
 * <li>All other channels are grouped by register table and poll interval and sorted by address.</li>
 * <li>Neighbours are merged while the gap between them is at most {@code maxGap} registers and the request stays
 * within {@code maxBlockRegisters}. A multi-register value is never cut.</li>
 * <li>Automatic grouping stops at channels with {@code block: none}. In {@code manual} and {@code off} modes only
 * explicitly named blocks are merged.</li>
 * </ol>
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
final class BlockPlanner {

    enum Mode {
        AUTO,
        MANUAL,
        OFF
    }

    /**
     * A linked channel as seen by the planner.
     *
     * @param length number of registers, or bits for coils and discrete inputs
     * @param block configured block name, {@code none}, or null
     */
    record Spec(String id, String inputType, int start, int length, long intervalMs, @Nullable String block) {
        int end() {
            return start + length;
        }
    }

    /** A planned read request. */
    record Block(String name, String inputType, int start, int length, long intervalMs, List<Spec> specs) {
        @Override
        public String toString() {
            return name + "=" + inputType + " " + start + "+" + length + " @"
                    + BigDecimal.valueOf(intervalMs, 3).stripTrailingZeros().toPlainString() + "s "
                    + specs.stream().map(Spec::id).toList();
        }
    }

    private static final String AUTO_BLOCK_PREFIX = "block";
    private static final String NO_BLOCK = "none";

    private BlockPlanner() {
    }

    /**
     * @param maxBlockRegisters maximum registers per request; for bit tables this is multiplied by 16
     * @return the requests, named blocks first
     */
    static List<Block> plan(List<Spec> specs, Mode mode, int maxBlockRegisters, int maxGap) {
        Map<String, List<Spec>> named = new LinkedHashMap<>();
        Map<String, List<Spec>> groups = new LinkedHashMap<>();
        for (Spec s : specs) {
            Map<String, List<Spec>> target = isNamed(s) ? named : groups;
            String key = (isNamed(s) ? s.block() : "") + "|" + s.inputType() + "|" + s.intervalMs();
            List<Spec> group = target.getOrDefault(key, new ArrayList<>());
            group.add(s);
            target.put(key, group);
        }

        List<Block> result = new ArrayList<>();
        for (List<Spec> group : named.values()) {
            for (List<Spec> part : merge(group, MAX_REGISTERS_READ_COUNT, (block, s) -> true)) {
                result.add(block(String.valueOf(part.getFirst().block()), part));
            }
        }
        Set<String> namedBlocks = named.values().stream().map(group -> String.valueOf(group.getFirst().block()))
                .collect(Collectors.toSet());
        int autoCounter = 1;
        for (List<Spec> group : groups.values()) {
            for (List<Spec> part : merge(group, Math.clamp(maxBlockRegisters, 1, MAX_REGISTERS_READ_COUNT),
                    (block, s) -> !isSingle(s, mode) && !isSingle(block.getFirst(), mode)
                            && s.start() - endOf(block) <= maxGap)) {
                // an automatic name must not look like a configured one
                while (namedBlocks.contains(AUTO_BLOCK_PREFIX + autoCounter)) {
                    autoCounter++;
                }
                result.add(block(AUTO_BLOCK_PREFIX + autoCounter++, part));
            }
        }
        return result;
    }

    /**
     * Cuts channels of one table into blocks, in the order of their addresses.
     *
     * @param canJoin whether a channel may be added to the block before it, apart from the size of the block
     */
    private static List<List<Spec>> merge(List<Spec> group, int limitRegisters, BiPredicate<List<Spec>, Spec> canJoin) {
        List<Spec> sorted = new ArrayList<>(group);
        sorted.sort(Comparator.comparingInt(Spec::start).thenComparing(Spec::id));
        int limit = isBitType(sorted.getFirst().inputType()) ? limitRegisters * 16 : limitRegisters;
        List<List<Spec>> result = new ArrayList<>();
        List<Spec> current = new ArrayList<>();
        for (Spec s : sorted) {
            if (!current.isEmpty() && (Math.max(endOf(current), s.end()) - current.getFirst().start() > limit
                    || !canJoin.test(current, s))) {
                result.add(current);
                current = new ArrayList<>();
            }
            current.add(s);
        }
        result.add(current);
        return result;
    }

    private static int endOf(List<Spec> specs) {
        return specs.stream().mapToInt(Spec::end).max().orElse(0);
    }

    private static boolean isNamed(Spec s) {
        String block = s.block();
        return block != null && !block.isBlank() && !NO_BLOCK.equalsIgnoreCase(block);
    }

    private static boolean isSingle(Spec s, Mode mode) {
        return mode != Mode.AUTO || NO_BLOCK.equalsIgnoreCase(s.block());
    }

    private static Block block(String name, List<Spec> specs) {
        Spec first = specs.getFirst();
        return new Block(name, first.inputType(), first.start(), endOf(specs) - first.start(), first.intervalMs(),
                List.copyOf(specs));
    }

    static boolean isBitType(String inputType) {
        return "coil".equals(inputType) || "discrete_input".equals(inputType);
    }
}
