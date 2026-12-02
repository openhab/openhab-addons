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

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Tests for {@link PollManager}
 *
 * @author Eloy Paris - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "unchecked", "rawtypes" })
public class PollManagerTest {
    private static final long POLL_INTERVAL = 300_000L;

    private ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private ScheduledFuture job = mock(ScheduledFuture.class);

    @BeforeEach
    public void setUp() {
        scheduler = mock(ScheduledExecutorService.class);
        job = mock(ScheduledFuture.class);
        when(scheduler.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(job);
    }

    private Device mockDevice() {
        return mock(Device.class);
    }

    @Test
    public void usesSingleShortIntervalJob() {
        PollManager manager = new PollManager(POLL_INTERVAL, scheduler);
        manager.setDeviceCount(10);
        for (int i = 0; i < 5; i++) {
            assertTrue(manager.startPolling(mockDevice()));
        }
        assertEquals(5, manager.getPollCount());

        ArgumentCaptor<Long> period = ArgumentCaptor.forClass(Long.class);
        verify(scheduler, times(1)).scheduleWithFixedDelay(any(), anyLong(), period.capture(),
                eq(TimeUnit.MILLISECONDS));
        assertTrue(period.getValue() < 65_000L);
    }

    @Test
    public void pollsOnlyDueDevices() {
        PollManager manager = new PollManager(POLL_INTERVAL, scheduler);
        manager.setDeviceCount(10);
        Device first = mockDevice();
        Device second = mockDevice();
        manager.startPolling(first);
        manager.startPolling(second);

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleWithFixedDelay(task.capture(), anyLong(), anyLong(), any(TimeUnit.class));

        task.getValue().run();
        task.getValue().run();
        verify(first, times(1)).poll(0L);
        verify(second, never()).poll(anyLong());
    }

    @Test
    public void doesNotSkipDuePollWhenPaused() {
        PollManager manager = new PollManager(POLL_INTERVAL, scheduler);
        Device device = mockDevice();
        manager.startPolling(device);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).scheduleWithFixedDelay(task.capture(), anyLong(), anyLong(), any(TimeUnit.class));

        manager.pause();
        task.getValue().run();
        verify(device, never()).poll(anyLong());

        manager.resume();
        task.getValue().run();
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

        PollManager manager = new PollManager(10_000L, executor);
        Device device = mockDevice();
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
    public void cancelsJobWhenNoDeviceLeft() {
        PollManager manager = new PollManager(POLL_INTERVAL, scheduler);
        Device device = mockDevice();
        manager.startPolling(device);
        manager.stopPolling(device);
        assertEquals(0, manager.getPollCount());
        verify(job).cancel(false);

        manager.startPolling(device);
        verify(scheduler, times(2)).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
        manager.stop();
        verify(job, times(2)).cancel(false);
    }

    @Test
    public void rejectsDeviceWhenPollIntervalTooShort() {
        PollManager manager = new PollManager(10_000L, scheduler);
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
