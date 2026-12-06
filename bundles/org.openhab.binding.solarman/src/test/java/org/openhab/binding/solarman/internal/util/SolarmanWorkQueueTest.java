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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Verifies non-blocking submission, serialization, bounded capacity and cancellation without sleeping.
 *
 * @author Ricardo Costa - Initial contribution
 */
@NonNullByDefault
class SolarmanWorkQueueTest {
    @Test
    void coalescesRefreshAfterSixQueuedCommands() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        AtomicReference<Runnable> tick = new AtomicReference<>();
        AtomicReference<Runnable> refresh = new AtomicReference<>();
        doAnswer(invocation -> {
            tick.set(invocation.getArgument(0));
            return future;
        }).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(250L), eq(250L), eq(TimeUnit.MILLISECONDS));
        doAnswer(invocation -> {
            refresh.set(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        }).when(scheduler).schedule(any(Runnable.class), eq(2000L), eq(TimeUnit.MILLISECONDS));
        List<String> calls = new ArrayList<>();
        try (SolarmanWorkQueue queue = new SolarmanWorkQueue(scheduler, () -> calls.add("poll"), 30,
                error -> fail(error.getMessage()), () -> 1L)) {
            Objects.requireNonNull(tick.get()).run();
            calls.clear();
            for (int i = 1; i <= 6; i++) {
                int command = i;
                assertTrue(queue.submit(() -> calls.add("write-" + command)));
            }
            for (int i = 0; i < 6; i++) {
                Objects.requireNonNull(tick.get()).run();
            }
            assertEquals(List.of("write-1", "write-2", "write-3", "write-4", "write-5", "write-6"), calls);
            Objects.requireNonNull(refresh.get()).run();
            Objects.requireNonNull(tick.get()).run();
            assertEquals("poll", calls.getLast());
            assertEquals(7, calls.size());
            Objects.requireNonNull(tick.get()).run();
            assertEquals(7, calls.size(), "A completed burst must not leave extra refresh requests");
        }
    }

    @Test
    void serializesCommandsAndPollingAndCancelsEverything() {
        Fixture fixture = new Fixture(30);
        fixture.tick();
        fixture.calls.clear();
        assertTrue(fixture.queue.submit(() -> fixture.calls.add("write-1")));
        assertTrue(fixture.queue.submit(() -> fixture.calls.add("write-2")));
        assertTrue(fixture.calls.isEmpty(), "Submitting must not execute payload construction or I/O");
        fixture.tick();
        fixture.tick();
        assertEquals(List.of("write-1", "write-2"), fixture.calls);
        verify(fixture.refreshFutures.getFirst()).cancel(false);
        for (int i = 0; i < 32; i++) {
            assertTrue(fixture.queue.submit(() -> fixture.calls.add("queued")));
        }
        assertFalse(fixture.queue.submit(() -> fixture.calls.add("overflow")));
        fixture.queue.close();
        fixture.refreshes.getLast().run();
        fixture.tick();
        assertEquals(List.of("write-1", "write-2"), fixture.calls);
        assertFalse(fixture.queue.submit(() -> fixture.calls.add("after-dispose")));
        verify(fixture.refreshFutures.getLast()).cancel(false);
        verify(fixture.future).cancel(true);
        verify(fixture.scheduler, never()).shutdown();
        verify(fixture.scheduler, never()).shutdownNow();
    }

    @Test
    void refreshesAfterSixthCommandFailsAndContinuesWithLaterCommands() {
        Fixture fixture = new Fixture(30);
        try (SolarmanWorkQueue queue = fixture.queue) {
            fixture.tick();
            fixture.calls.clear();
            for (int period = 1; period <= 6; period++) {
                int current = period;
                assertTrue(queue.submit(() -> {
                    fixture.calls.add("write-" + current);
                    if (current == 6) {
                        throw new IllegalStateException("Write failed");
                    }
                }));
            }
            for (int period = 1; period <= 6; period++) {
                fixture.tick();
            }
            assertEquals(List.of("write-1", "write-2", "write-3", "write-4", "write-5", "write-6", "error"),
                    fixture.calls);
            fixture.completeWriteRefresh();
            assertEquals("poll", fixture.calls.getLast());
            assertEquals(8, fixture.calls.size());
            assertTrue(queue.submit(() -> fixture.calls.add("next-write")));
            fixture.tick();
            fixture.completeWriteRefresh();
            assertEquals(List.of("next-write", "poll"), fixture.calls.subList(8, 10));
            for (ScheduledFuture<?> refresh : fixture.refreshFutures.subList(0, 5)) {
                verify(refresh).cancel(false);
            }
        }
        verify(fixture.future).cancel(true);
    }

    @Test
    void periodicPollingContinuesWhileCommandsKeepResettingWriteRefresh() {
        Fixture fixture = new Fixture(1);
        try (SolarmanWorkQueue queue = fixture.queue) {
            fixture.tick();
            fixture.calls.clear();
            for (int i = 1; i <= 6; i++) {
                int current = i;
                assertTrue(queue.submit(() -> fixture.calls.add("write-" + current)));
            }
            for (int i = 0; i < 6; i++) {
                fixture.time.addAndGet(TimeUnit.MILLISECONDS.toNanos(250));
                fixture.tick();
            }
            assertEquals(List.of("write-1", "write-2", "write-3", "write-4", "poll", "write-5", "write-6"),
                    fixture.calls);
            fixture.time.addAndGet(TimeUnit.SECONDS.toNanos(1));
            fixture.tick();
            assertEquals(8, fixture.calls.size(), "Idle periodic polling must continue too");
            assertEquals("poll", fixture.calls.getLast());
        }
    }

    @Test
    void explicitRefreshDoesNotWaitForWriteDebounce() {
        Fixture fixture = new Fixture(30);
        try (SolarmanWorkQueue queue = fixture.queue) {
            fixture.tick();
            fixture.calls.clear();
            assertTrue(queue.submit(() -> fixture.calls.add("write")));
            fixture.tick();
            assertEquals(List.of("write"), fixture.calls);
            queue.requestRefresh();
            queue.requestRefresh();
            fixture.tick();
            fixture.tick();
            assertEquals(List.of("write", "poll"), fixture.calls);
            queue.requestRefresh();
            fixture.tick();
            assertEquals(List.of("write", "poll", "poll"), fixture.calls);
        }
    }

    @Test
    void preservesRefreshRequestedDuringPollWithoutReentrantIo() {
        Fixture fixture = new Fixture(30);
        try (SolarmanWorkQueue queue = fixture.queue) {
            fixture.onPoll = () -> {
                queue.requestRefresh();
                fixture.onPoll = () -> {
                };
                fixture.tick();
            };
            fixture.tick();
            assertEquals(List.of("poll"), fixture.calls);
            fixture.tick();
            fixture.tick();
            assertEquals(List.of("poll", "poll"), fixture.calls);
        }
    }

    @Test
    void disposalDuringCommandCannotScheduleAnotherRefresh() {
        Fixture fixture = new Fixture(30);
        fixture.tick();
        fixture.calls.clear();
        assertTrue(fixture.queue.submit(() -> {
            fixture.calls.add("write");
            fixture.queue.close();
        }));
        fixture.tick();
        fixture.tick();
        assertEquals(List.of("write"), fixture.calls);
        verify(fixture.scheduler, never()).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
        verify(fixture.future).cancel(true);
    }

    @Test
    void pollFailureDoesNotPreventLaterRefresh() {
        Fixture fixture = new Fixture(30);
        try (SolarmanWorkQueue queue = fixture.queue) {
            fixture.onPoll = () -> {
                throw new IllegalStateException("Read failed");
            };
            fixture.tick();
            assertEquals(List.of("poll", "error"), fixture.calls);
            fixture.onPoll = () -> {
            };
            queue.requestRefresh();
            fixture.tick();
            assertEquals(List.of("poll", "error", "poll"), fixture.calls);
        }
    }

    private static class Fixture {
        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final ScheduledFuture<?> future = mock(ScheduledFuture.class);
        final List<String> calls = new ArrayList<>();
        final List<Runnable> refreshes = new ArrayList<>();
        final List<ScheduledFuture<?>> refreshFutures = new ArrayList<>();
        final AtomicLong time = new AtomicLong(1);
        final AtomicReference<Runnable> tick = new AtomicReference<>();
        final SolarmanWorkQueue queue;
        Runnable onPoll = () -> {
        };

        Fixture(int interval) {
            doAnswer(invocation -> {
                tick.set(invocation.getArgument(0));
                return future;
            }).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(250L), eq(250L),
                    eq(TimeUnit.MILLISECONDS));
            doAnswer(invocation -> {
                refreshes.add(invocation.getArgument(0));
                ScheduledFuture<?> refresh = mock(ScheduledFuture.class);
                refreshFutures.add(refresh);
                return refresh;
            }).when(scheduler).schedule(any(Runnable.class), eq(2000L), eq(TimeUnit.MILLISECONDS));
            queue = new SolarmanWorkQueue(scheduler, () -> {
                calls.add("poll");
                onPoll.run();
            }, interval, error -> calls.add("error"), time::get);
        }

        void tick() {
            Objects.requireNonNull(tick.get()).run();
        }

        void completeWriteRefresh() {
            time.addAndGet(TimeUnit.SECONDS.toNanos(2));
            refreshes.getLast().run();
            tick();
        }
    }
}
