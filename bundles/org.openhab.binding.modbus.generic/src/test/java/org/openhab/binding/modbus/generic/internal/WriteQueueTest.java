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

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests the order of the writes.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class WriteQueueTest {
    private final List<String> submitted = new ArrayList<>();
    private final WriteQueue queue = new WriteQueue();

    private Future<?> submit(String name) {
        submitted.add(name);
        return new CompletableFuture<>();
    }

    @Test
    void continuationRunsBeforeWaitingWrites() {
        queue.add(() -> submit("read"));
        queue.add(() -> submit("next"));
        queue.proceed(() -> submit("write"));
        assertEquals(List.of("read", "write"), submitted);
        queue.next();
        assertEquals(List.of("read", "write", "next"), submitted);
    }

    @Test
    void stepWithNothingToSendDoesNotBlock() {
        queue.add(() -> submit("a"));
        queue.add(() -> null);
        queue.add(() -> submit("b"));
        queue.next();
        assertEquals(List.of("a", "b"), submitted);
    }

    @Test
    void cancelledRequestDoesNotBlock() {
        CompletableFuture<?> request = new CompletableFuture<>();
        queue.add(() -> request);
        request.cancel(true);
        queue.add(() -> submit("b"));
        assertEquals(List.of("b"), submitted);
    }

    @Test
    void nothingStartsAfterClose() {
        queue.add(() -> submit("a"));
        queue.add(() -> submit("b"));
        queue.close();
        queue.next();
        queue.proceed(() -> submit("c"));
        assertEquals(List.of("a"), submitted);
    }
}
