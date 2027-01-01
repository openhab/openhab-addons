/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.knx.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.knx.internal.handler.KNXBridgeBaseThingHandler.CommandExtensionData.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.knx.internal.handler.KNXBridgeBaseThingHandler.CommandExtensionData;

/**
 * Tests for the bounded unknown group address list in {@link CommandExtensionData}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class CommandExtensionDataTest {

    private static final int THREADS = 8;

    private static long sum(CommandExtensionData data) {
        return data.unknownGA().values().stream().mapToLong(Long::longValue).sum();
    }

    private static void runParallel(int tasks, IntConsumer body) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < tasks; t++) {
                final int task = t;
                futures.add(executor.submit(() -> {
                    start.await();
                    body.accept(task);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void newLinesBeyondLimitGoToOverflowLine() {
        CommandExtensionData data = new CommandExtensionData(new ConcurrentSkipListMap<>());
        int calls = MAX_UNKNOWN_GA_LINES + 500;
        for (int i = 0; i < calls; i++) {
            data.countUnknownGA(String.format(" 1/2/%05d  GROUP_WRITE(02)", i));
        }
        assertEquals(MAX_UNKNOWN_GA_LINES + 1, data.unknownGA().size());
        assertEquals(500L, data.unknownGA().get(UNKNOWN_GA_OVERFLOW_LINE));
        assertEquals(UNKNOWN_GA_OVERFLOW_LINE, data.unknownGA().lastKey());
        assertEquals(calls, sum(data));
    }

    @Test
    void newLinesBeyondLimitInParallelOvershootOnlySlightly() throws Exception {
        CommandExtensionData data = new CommandExtensionData(new ConcurrentSkipListMap<>());
        int calls = MAX_UNKNOWN_GA_LINES + 2000;
        runParallel(THREADS, task -> {
            for (int i = task; i < calls; i += THREADS) {
                data.countUnknownGA(String.format(" 1/2/%05d  GROUP_WRITE(02)", i));
            }
        });
        assertTrue(data.unknownGA().size() >= MAX_UNKNOWN_GA_LINES + 1);
        assertTrue(data.unknownGA().size() <= MAX_UNKNOWN_GA_LINES + 1 + 2 * THREADS);
        assertTrue(data.unknownGA().containsKey(UNKNOWN_GA_OVERFLOW_LINE));
        assertEquals(calls, sum(data));
    }

    @Test
    void knownLineKeepsCountingWhenListIsFull() {
        CommandExtensionData data = new CommandExtensionData(new ConcurrentSkipListMap<>());
        String known = " 0/0/  1  GROUP_WRITE(02)";
        data.countUnknownGA(known);
        for (int i = 0; i < MAX_UNKNOWN_GA_LINES + 10; i++) {
            data.countUnknownGA(String.format(" 1/2/%05d  GROUP_WRITE(02)", i));
        }
        data.countUnknownGA(known);
        data.countUnknownGA(known);
        assertEquals(3L, data.unknownGA().get(known));
    }

    @Test
    void sameLineFromManyThreadsIsCountedExactly() throws Exception {
        CommandExtensionData data = new CommandExtensionData(new ConcurrentSkipListMap<>());
        int perTask = 5000;
        runParallel(THREADS, task -> {
            for (int i = 0; i < perTask; i++) {
                data.countUnknownGA(" 1/2/  3  GROUP_WRITE(02)");
            }
        });
        assertEquals(1, data.unknownGA().size());
        assertEquals((long) THREADS * perTask, data.unknownGA().get(" 1/2/  3  GROUP_WRITE(02)"));
    }
}
