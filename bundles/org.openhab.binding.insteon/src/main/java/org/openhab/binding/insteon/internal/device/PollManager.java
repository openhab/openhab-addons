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

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Class that manages device poll scheduling
 *
 * @author Bernd Pfrommer - Initial contribution
 * @author Rob Nielsen - Port to openHAB 2 insteon binding
 * @author Jeremy Setton - Rewrite insteon binding
 */
@NonNullByDefault
public class PollManager {
    private static final long MIN_MSEC_BETWEEN_POLLS = 2000L;
    private static final long MAX_IDLE_WAIT = 30_000L;

    private final Logger logger = LoggerFactory.getLogger(PollManager.class);

    private final long pollInterval;
    private final ScheduledExecutorService scheduler;
    private final LongSupplier clock;
    private final long maxIdleWait;
    private final Map<Device, PollState> polls = new ConcurrentHashMap<>();
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private volatile int deviceCount = 0;
    private @Nullable ScheduledFuture<?> job;
    private long jobDue;

    private static class PollState {
        private long nextPoll;

        private PollState(long nextPoll) {
            this.nextPoll = nextPoll;
        }
    }

    public PollManager(long pollInterval, ScheduledExecutorService scheduler) {
        this(pollInterval, scheduler, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), MAX_IDLE_WAIT);
    }

    PollManager(long pollInterval, ScheduledExecutorService scheduler, LongSupplier clock, long maxIdleWait) {
        this.pollInterval = pollInterval;
        this.scheduler = scheduler;
        this.clock = clock;
        this.maxIdleWait = maxIdleWait;
    }

    public int getPollCount() {
        return polls.size();
    }

    public void setDeviceCount(int deviceCount) {
        this.deviceCount = deviceCount;
    }

    /**
     * Pauses poll manager
     */
    public void pause() {
        if (!paused.getAndSet(true)) {
            logger.debug("pausing poll manager");
        }
    }

    /**
     * Resumes poll manager
     */
    public void resume() {
        if (paused.getAndSet(false)) {
            logger.debug("resuming poll manager");
            synchronized (this) {
                scheduleJob();
            }
        }
    }

    /**
     * Stops poll manager
     */
    public synchronized void stop() {
        logger.debug("stopping poll manager");
        paused.set(false);
        cancelJob();
        polls.clear();
    }

    /**
     * Starts polling a given device
     *
     * @param device the device to start polling
     * @return true if polling is scheduled, otherwise false
     */
    public synchronized boolean startPolling(Device device) {
        if (polls.containsKey(device)) {
            logger.trace("device {} already being polled", device.getAddress());
            return true;
        }

        long pollDelay = getNextPollDelay();
        if (pollDelay > pollInterval) {
            logger.warn("device {} cannot be polled, increase the poll interval to allow for more devices to be polled",
                    device.getAddress());
            return false;
        }

        logger.debug("start polling device {} in {} msec", device.getAddress(), pollDelay);

        polls.put(device, new PollState(now() + pollDelay));
        scheduleJob();

        return true;
    }

    /**
     * Stops polling a given device
     *
     * @param device the device to stop polling
     */
    public synchronized void stopPolling(Device device) {
        if (polls.remove(device) != null) {
            logger.debug("stopped polling device {}", device.getAddress());
        }
        if (polls.isEmpty()) {
            cancelJob();
        }
    }

    /**
     * Schedules the poll job at the next poll deadline, unless already scheduled earlier
     *
     * A single poll job is used, instead of a job per device for each poll interval, and its delay is bounded by a
     * maximum idle wait shorter than the scheduler thread keep alive time. This guarantees the scheduler always has a
     * task due within that time, as otherwise its idle worker threads can all time out and never run any later
     * scheduled job.
     */
    private void scheduleJob() {
        if (polls.isEmpty()) {
            cancelJob();
            return;
        }
        long now = now();
        long due = now + maxIdleWait;
        if (!paused.get()) {
            for (PollState state : polls.values()) {
                due = Math.min(due, Math.max(state.nextPoll, now));
            }
        }
        ScheduledFuture<?> job = this.job;
        if (job != null && !job.isDone() && jobDue <= due) {
            return;
        }
        cancelJob();
        this.job = scheduler.schedule(this::pollDueDevices, due - now, TimeUnit.MILLISECONDS);
        this.jobDue = due;
    }

    private void cancelJob() {
        ScheduledFuture<?> job = this.job;
        if (job != null) {
            job.cancel(false);
            this.job = null;
        }
    }

    private long now() {
        return clock.getAsLong();
    }

    /**
     * Returns the next poll delay
     *
     * @return the next poll delay
     */
    private long getNextPollDelay() {
        long now = now();
        long desiredDelay = polls.size() * pollInterval / (deviceCount + 1);
        Iterator<Long> iterator = polls.values().stream().map(state -> Math.max(state.nextPoll - now, 0L))
                .filter(delay -> delay >= desiredDelay - MIN_MSEC_BETWEEN_POLLS).sorted().iterator();

        long pollDelay = desiredDelay;
        while (iterator.hasNext()) {
            long delay = iterator.next();
            if (delay >= pollDelay + MIN_MSEC_BETWEEN_POLLS) {
                break;
            }
            pollDelay = delay + MIN_MSEC_BETWEEN_POLLS;
        }
        return pollDelay;
    }

    /**
     * Polls all devices due for polling and schedules the next poll job
     *
     * Nothing is polled while paused, so that polls due in the meantime are not skipped but done once resumed.
     */
    private void pollDueDevices() {
        try {
            List<Device> devices;
            synchronized (this) {
                long now = now();
                devices = polls.entrySet().stream().filter(entry -> entry.getValue().nextPoll <= now)
                        .sorted(Comparator.comparingLong(entry -> entry.getValue().nextPoll)).map(Map.Entry::getKey)
                        .toList();
            }
            for (Device device : devices) {
                // the poll manager may be paused or the device removed while polling previous devices of the batch,
                // in which case the remaining deadlines are left due to be polled once resumed
                synchronized (this) {
                    if (paused.get()) {
                        logger.trace("poll manager paused, skipping polls");
                        break;
                    }
                    long now = now();
                    PollState state = polls.get(device);
                    if (state == null || state.nextPoll > now) {
                        continue;
                    }
                    state.nextPoll += pollInterval;
                    if (state.nextPoll <= now) {
                        state.nextPoll = now + pollInterval;
                    }
                }
                try {
                    pollDevice(device);
                } catch (RuntimeException e) {
                    logger.warn("error while polling device {}", device.getAddress(), e);
                }
            }
        } catch (RuntimeException e) {
            logger.warn("error while polling devices", e);
        } finally {
            synchronized (this) {
                cancelJob();
                scheduleJob();
            }
        }
    }

    /**
     * Polls a device
     *
     * @param device the device to poll
     */
    private void pollDevice(Device device) {
        logger.debug("polling device {}", device.getAddress());
        device.poll(0L);
        logger.trace("next poll for {} scheduled in {} msec", device.getAddress(), pollInterval);
    }
}
