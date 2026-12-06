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
package org.openhab.binding.insteon.internal.device;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link PollManager}
 *
 * @author Eloy Paris - Initial contribution
 */
@NonNullByDefault
public class PollManagerTest {
    private static final long MAX_IDLE_WAIT = 30_000L;

    private final List<Task> tasks = new ArrayList<>();
    private final Map<Device, List<Long>> pollTimes = new HashMap<>();
    private ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private long now = 1_000_000L;

    private static class Task {
        private final Runnable runnable;
        private final long due;
        private final long delay;
        private boolean done;

        private Task(Runnable runnable, long due, long delay) {
            this.runnable = runnable;
            this.due = due;
            this.delay = delay;
        }
    }

    @BeforeEach
    public void setUp() {
        tasks.clear();
        pollTimes.clear();
        scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            long delay = invocation.getArgument(1);
            Task task = new Task(invocation.getArgument(0), now + delay, delay);
            tasks.add(task);
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            when(future.cancel(anyBoolean())).thenAnswer(i -> task.done = true);
            when(future.isDone()).thenAnswer(i -> task.done);
            return future;
        });
    }

    private PollManager createManager(long pollInterval) {
        return new PollManager(pollInterval, scheduler, () -> now, MAX_IDLE_WAIT);
    }

    private Device mockDevice() {
        Device device = mock(Device.class);
        doAnswer(invocation -> {
            List<Long> times = pollTimes.get(device);
            if (times == null) {
                times = new ArrayList<>();
                pollTimes.put(device, times);
            }
            return times.add(now);
        }).when(device).poll(anyLong());
        return device;
    }

    private List<Task> pendingTasks() {
        return tasks.stream().filter(task -> !task.done).toList();
    }

    private void advanceTo(long time) {
        while (true) {
            Task next = pendingTasks().stream().filter(task -> task.due <= time)
                    .min((a, b) -> Long.compare(a.due, b.due)).orElse(null);
            if (next == null) {
                break;
            }
            now = next.due;
            next.done = true;
            next.runnable.run();
        }
        now = time;
    }

    @Test
    public void pollsAdmittedDevicesEveryIntervalAtCapacity() {
        long pollInterval = 6_000L;
        PollManager manager = createManager(pollInterval);
        manager.setDeviceCount(3);
        long start = now;
        List<Device> devices = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Device device = mockDevice();
            assertTrue(manager.startPolling(device));
            devices.add(device);
        }
        assertFalse(manager.startPolling(mockDevice()));

        advanceTo(start + 10 * pollInterval);

        for (int i = 0; i < devices.size(); i++) {
            List<Long> times = pollTimes.get(devices.get(i));
            assertNotNull(times);
            assertEquals(start + i * 2_000L, times.get(0));
            for (int j = 1; j < times.size(); j++) {
                assertEquals(pollInterval, times.get(j) - times.get(j - 1));
            }
            assertTrue(times.size() >= 10);
        }
    }

    @Test
    public void boundsIdleWaitBetweenPolls() {
        long pollInterval = 3_600_000L;
        PollManager manager = createManager(pollInterval);
        Device device = mockDevice();
        long start = now;
        manager.startPolling(device);

        advanceTo(start + 2 * pollInterval);

        assertEquals(List.of(start, start + pollInterval, start + 2 * pollInterval), pollTimes.get(device));
        assertTrue(tasks.stream().allMatch(task -> task.delay <= MAX_IDLE_WAIT));
        assertEquals(1, pendingTasks().size());
    }

    @Test
    public void pollsOnlyDueDevices() {
        PollManager manager = createManager(300_000L);
        manager.setDeviceCount(10);
        Device first = mockDevice();
        Device second = mockDevice();
        manager.startPolling(first);
        manager.startPolling(second);

        advanceTo(now + 1_000L);
        verify(first, times(1)).poll(0L);
        verify(second, never()).poll(anyLong());
    }

    @Test
    public void doesNotSkipDuePollWhenPaused() {
        PollManager manager = createManager(300_000L);
        Device device = mockDevice();
        manager.pause();
        manager.startPolling(device);

        advanceTo(now + 60_000L);
        verify(device, never()).poll(anyLong());

        manager.resume();
        advanceTo(now);
        verify(device, times(1)).poll(0L);
    }

    @Test
    public void keepsPollingWhenIdleThreadsTimeOut() {
        // pool settings as in openhab core (with a shorter keep alive time) and permanently busy workers as for the
        // insteon port reader and writer jobs
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(5);
        executor.setKeepAliveTime(5, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        CountDownLatch release = new CountDownLatch(1);
        Runnable blocker = () -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        executor.execute(blocker);
        executor.execute(blocker);

        PollManager manager = new PollManager(10_000L, executor, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()),
                2_000L);
        Device device = mock(Device.class);
        try {
            manager.startPolling(device);
            // second poll is due over the thread keep alive time after the first one
            verify(device, timeout(60_000).times(2)).poll(0L);
        } finally {
            manager.stop();
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    public void stopsBatchWhenPausedDuringPolling() {
        long pollInterval = 300_000L;
        PollManager manager = createManager(pollInterval);
        manager.setDeviceCount(1);
        Device first = mockDevice();
        Device second = mockDevice();
        long start = now;
        manager.pause();
        manager.startPolling(first);
        manager.startPolling(second);
        doAnswer(invocation -> {
            manager.pause();
            return null;
        }).doNothing().when(first).poll(anyLong());

        // both devices are due once resumed, and the first poll pauses the poll manager
        advanceTo(start + 200_000L);
        manager.resume();
        advanceTo(now + 60_000L);
        verify(first, times(1)).poll(0L);
        verify(second, never()).poll(anyLong());

        long resumed = now;
        manager.resume();
        advanceTo(start + 160_000L + pollInterval);
        assertEquals(List.of(resumed, start + 150_000L + pollInterval), pollTimes.get(second));
    }

    @Test
    public void skipsDeviceRemovedDuringBatch() {
        PollManager manager = createManager(300_000L);
        manager.setDeviceCount(1);
        Device first = mockDevice();
        Device second = mockDevice();
        manager.pause();
        manager.startPolling(first);
        manager.startPolling(second);
        doAnswer(invocation -> {
            manager.stopPolling(second);
            return null;
        }).when(first).poll(anyLong());

        advanceTo(now + 200_000L);
        manager.resume();
        advanceTo(now + 1_000L);
        verify(first, times(1)).poll(0L);
        verify(second, never()).poll(anyLong());
        assertEquals(1, manager.getPollCount());
    }

    @Test
    public void cancelsJobWhenNoDeviceLeft() {
        PollManager manager = createManager(300_000L);
        Device device = mockDevice();
        manager.startPolling(device);
        assertEquals(1, pendingTasks().size());
        manager.stopPolling(device);
        assertEquals(0, manager.getPollCount());
        assertEquals(0, pendingTasks().size());

        manager.startPolling(device);
        assertEquals(1, pendingTasks().size());
        manager.stop();
        assertEquals(0, pendingTasks().size());
    }

    @Test
    public void rejectsDeviceWhenPollIntervalTooShort() {
        PollManager manager = createManager(10_000L);
        manager.setDeviceCount(3);
        int accepted = 0;
        for (int i = 0; i < 20; i++) {
            if (manager.startPolling(mockDevice())) {
                accepted++;
            }
        }
        assertTrue(accepted < 20);
        assertEquals(accepted, manager.getPollCount());
    }
}
