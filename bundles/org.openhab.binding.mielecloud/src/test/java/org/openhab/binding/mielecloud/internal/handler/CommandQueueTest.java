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
package org.openhab.binding.mielecloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mielecloud.internal.webservice.exception.RequestBudgetExhaustedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;

/**
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class CommandQueueTest {
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final AtomicLong now = new AtomicLong();
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final CommandQueue queue = new CommandQueue(scheduler, now::get);
    private final List<String> sent = new ArrayList<>();
    private final List<Exception> errors = new ArrayList<>();

    @BeforeEach
    public void setUp() {
        doAnswer(invocation -> tasks.add(invocation.getArgument(0))).when(scheduler).execute(any(Runnable.class));
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        });
    }

    private void runTasks() {
        Runnable task;
        while ((task = tasks.poll()) != null) {
            task.run();
        }
    }

    private Runnable refusedOnce(String name, long waitSeconds) {
        var refused = new AtomicBoolean();
        return () -> {
            if (!refused.getAndSet(true)) {
                throw new RequestBudgetExhaustedException("used up", Duration.ofSeconds(waitSeconds));
            }
            sent.add(name);
        };
    }

    @Test
    public void aWaitingCommandIsNotOvertakenByALaterOne() {
        // given:
        queue.submit(refusedOnce("on", 20), errors::add);
        queue.submit(() -> sent.add("off"), errors::add);

        // when:
        runTasks();

        // then:
        assertEquals(List.of("on", "off"), sent);
        assertTrue(errors.isEmpty());
    }

    @Test
    public void aCommandHasOneDeadlineAcrossItsAttempts() {
        // given: a slot that never comes, offered again 20 s later each time
        queue.submit(() -> {
            throw new RequestBudgetExhaustedException("used up", Duration.ofSeconds(20));
        }, errors::add);

        // when:
        tasks.remove().run();
        now.set(20_000);
        tasks.remove().run();

        // then:
        assertEquals(1, errors.size());
        assertInstanceOf(TooManyRequestsException.class, errors.get(0));
        assertTrue(tasks.isEmpty());
    }

    @Test
    public void aCommandThatExpiresBehindAnotherOneIsNotSent() {
        // given: a request that takes 31 s, with a new command arriving at its end
        queue.submit(() -> {
            now.set(31_000);
            sent.add("slow");
            queue.submit(() -> sent.add("new"), errors::add);
        }, errors::add);
        queue.submit(() -> sent.add("expired"), errors::add);

        // when:
        runTasks();

        // then:
        assertEquals(List.of("slow", "new"), sent);
        assertEquals(1, errors.size());
        assertInstanceOf(CommandExpiredException.class, errors.get(0));
    }

    @Test
    public void clearedCommandsAreNotSent() {
        // given:
        queue.submit(() -> sent.add("on"), errors::add);

        // when:
        queue.clear();
        runTasks();

        // then:
        assertTrue(sent.isEmpty());
    }
}
