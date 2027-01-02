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
package org.openhab.binding.ambeo.internal.api;

import static org.openhab.binding.ambeo.internal.api.AmbeoApiConstants.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link AmbeoEventQueue} receives the state changes the soundbar pushes, by long polling an event queue on the
 * device.
 * <p>
 * Polls are sent asynchronously, so no thread is blocked while the device holds a poll open. A queue that is lost,
 * for example because the soundbar restarted, is created again: right away if it worked before, otherwise after
 * {@link AmbeoApiConstants#EVENT_QUEUE_RETRY_DELAY_SECONDS}. The device offers no way to delete a queue; an abandoned
 * queue expires on the device.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class AmbeoEventQueue {

    private final Logger logger = LoggerFactory.getLogger(AmbeoEventQueue.class);

    private final AmbeoApiClient client;
    private final AmbeoModel model;
    private final ScheduledExecutorService scheduler;
    private final Consumer<AmbeoEvent> listener;

    private final Object lock = new Object();
    private boolean running;
    private boolean stopped;
    private @Nullable Future<?> pendingTask;
    private @Nullable CompletableFuture<List<AmbeoEvent>> activePoll;

    /**
     * @param listener receives the events on a thread of the scheduler
     */
    public AmbeoEventQueue(AmbeoApiClient client, AmbeoModel model, ScheduledExecutorService scheduler,
            Consumer<AmbeoEvent> listener) {
        this.client = client;
        this.model = model;
        this.scheduler = scheduler;
        this.listener = listener;
    }

    public AmbeoModel getModel() {
        return model;
    }

    /**
     * Starts receiving events. Has no effect once the queue was stopped.
     */
    public void start() {
        synchronized (lock) {
            if (running || stopped) {
                return;
            }
            running = true;
        }
        execute(this::createQueue);
    }

    /**
     * Stops receiving events for good. No event is delivered once this method returned, except by a delivery that is
     * already running.
     */
    public void stop() {
        Future<?> task;
        CompletableFuture<List<AmbeoEvent>> poll;
        synchronized (lock) {
            running = false;
            stopped = true;
            task = pendingTask;
            poll = activePoll;
            pendingTask = null;
            activePoll = null;
        }
        if (task != null) {
            task.cancel(true);
        }
        if (poll != null) {
            poll.cancel(true);
        }
    }

    private void createQueue() {
        if (!isRunning()) {
            return;
        }
        try {
            String queueId = client.createEventQueue(model);
            logger.debug("Created event queue {}", queueId);
            poll(queueId, false);
        } catch (AmbeoApiException e) {
            logger.debug("Could not create event queue, retrying in {} s: {}", EVENT_QUEUE_RETRY_DELAY_SECONDS,
                    e.getMessage());
            schedule(this::createQueue, EVENT_QUEUE_RETRY_DELAY_SECONDS);
        }
    }

    /**
     * @param answered whether the queue has answered a poll before, which shows that it can work
     */
    private void poll(String queueId, boolean answered) {
        if (!isRunning()) {
            return;
        }
        long startNanos = System.nanoTime();
        CompletableFuture<List<AmbeoEvent>> poll = client.pollEventQueue(model, queueId);
        synchronized (lock) {
            if (running) {
                activePoll = poll;
            }
        }
        if (!isRunning()) {
            poll.cancel(true);
            return;
        }
        poll.whenComplete((events, failure) -> {
            boolean heldOpen = System.nanoTime() - startNanos >= TimeUnit.SECONDS
                    .toNanos(EVENT_POLL_IDLE_DELAY_SECONDS);
            execute(() -> handlePollResult(queueId, answered, heldOpen, events, failure));
        });
    }

    /**
     * @param heldOpen whether the device held the poll open for a while before answering
     */
    private void handlePollResult(String queueId, boolean answered, boolean heldOpen, @Nullable List<AmbeoEvent> events,
            @Nullable Throwable failure) {
        if (!isRunning()) {
            return;
        }
        if (failure == null && events != null) {
            // Deliver before polling again, so that later events cannot overtake these on another thread.
            events.forEach(this::deliver);
            if (events.isEmpty() && !heldOpen) {
                schedule(() -> poll(queueId, true), EVENT_POLL_IDLE_DELAY_SECONDS);
            } else {
                poll(queueId, true);
            }
            return;
        }
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause()
                : failure;
        if (cause instanceof TimeoutException) {
            // The device did not answer within the poll timeout; the queue is still valid.
            poll(queueId, answered);
        } else if (answered) {
            logger.debug("Event queue {} lost, creating a new one: {}", queueId, String.valueOf(cause));
            createQueue();
        } else {
            logger.debug("Event queue {} failed, retrying in {} s: {}", queueId, EVENT_QUEUE_RETRY_DELAY_SECONDS,
                    String.valueOf(cause));
            schedule(this::createQueue, EVENT_QUEUE_RETRY_DELAY_SECONDS);
        }
    }

    private void deliver(AmbeoEvent event) {
        if (!isRunning()) {
            return;
        }
        try {
            listener.accept(event);
        } catch (RuntimeException e) {
            logger.warn("Unexpected error while handling event {}", event, e);
        }
    }

    private boolean isRunning() {
        synchronized (lock) {
            return running;
        }
    }

    private void execute(Runnable task) {
        synchronized (lock) {
            if (running) {
                pendingTask = scheduler.submit(task);
            }
        }
    }

    private void schedule(Runnable task, int delaySeconds) {
        synchronized (lock) {
            if (running) {
                pendingTask = scheduler.schedule(task, delaySeconds, TimeUnit.SECONDS);
            }
        }
    }
}
