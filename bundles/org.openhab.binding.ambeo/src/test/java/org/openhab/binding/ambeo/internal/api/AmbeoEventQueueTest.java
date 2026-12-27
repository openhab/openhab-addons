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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link AmbeoEventQueue}. Tasks submitted to the scheduler run only when the test runs them, so the tests
 * control the order of all steps.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
class AmbeoEventQueueTest {

    private static final String QUEUE_ID = "{queue-1}";

    private final AmbeoApiClient client = mock(AmbeoApiClient.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<Runnable> delayedTasks = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private final List<CompletableFuture<List<AmbeoEvent>>> polls = new ArrayList<>();
    private final List<AmbeoEvent> received = new ArrayList<>();
    private final AmbeoEventQueue queue = new AmbeoEventQueue(client, AmbeoModel.MAX, scheduler, received::add);

    @BeforeEach
    void setUp() throws AmbeoApiException {
        when(scheduler.submit(any(Runnable.class))).thenAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return mock(Future.class);
        });
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(invocation -> {
            delays.add(invocation.getArgument(1));
            delayedTasks.add(invocation.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        when(client.createEventQueue(AmbeoModel.MAX)).thenReturn(QUEUE_ID);
        when(client.pollEventQueue(AmbeoModel.MAX, QUEUE_ID)).thenAnswer(invocation -> {
            CompletableFuture<List<AmbeoEvent>> poll = new CompletableFuture<>();
            polls.add(poll);
            return poll;
        });
    }

    @Test
    void eventsAreDeliveredAndQueueIsPolledAgain() {
        queue.start();
        runTasks();

        polls.getLast().complete(List.of(new AmbeoEvent.Volume(20)));
        runTasks();

        assertEquals(List.of(new AmbeoEvent.Volume(20)), received);
        assertEquals(2, polls.size());
    }

    @Test
    void pollTimeoutKeepsQueue() throws AmbeoApiException {
        queue.start();
        runTasks();

        polls.getLast().completeExceptionally(new TimeoutException());
        runTasks();

        assertEquals(2, polls.size());
        verify(client, times(1)).createEventQueue(AmbeoModel.MAX);
    }

    @Test
    void lostQueueIsRecreatedRightAwayIfItWorkedBefore() throws AmbeoApiException {
        queue.start();
        runTasks();
        polls.getLast().complete(List.of(new AmbeoEvent.Volume(20)));
        runTasks();

        polls.getLast().completeExceptionally(new AmbeoApiException("HTTP 500"));
        runTasks();

        verify(client, times(2)).createEventQueue(AmbeoModel.MAX);
        assertTrue(delayedTasks.isEmpty());
        assertEquals(3, polls.size());
    }

    @Test
    void queueFailingRightAwayIsRetriedAfterDelay() throws AmbeoApiException {
        queue.start();
        runTasks();

        polls.getLast().completeExceptionally(new AmbeoApiException("HTTP 500"));
        runTasks();

        verify(client, times(1)).createEventQueue(AmbeoModel.MAX);
        assertEquals(List.of((long) AmbeoApiConstants.EVENT_QUEUE_RETRY_DELAY_SECONDS), delays);

        delayedTasks.removeFirst().run();
        verify(client, times(2)).createEventQueue(AmbeoModel.MAX);
    }

    @Test
    void failedCreationIsRetriedAfterDelay() throws AmbeoApiException {
        when(client.createEventQueue(AmbeoModel.MAX)).thenThrow(new AmbeoApiException("unreachable"))
                .thenReturn(QUEUE_ID);
        queue.start();
        runTasks();

        assertTrue(polls.isEmpty());
        assertEquals(List.of((long) AmbeoApiConstants.EVENT_QUEUE_RETRY_DELAY_SECONDS), delays);

        delayedTasks.removeFirst().run();
        assertEquals(1, polls.size());
    }

    @Test
    void emptyAnswerWithoutWaitingDoesNotCauseABusyLoop() throws AmbeoApiException {
        queue.start();
        runTasks();

        polls.getLast().complete(List.of());
        runTasks();

        assertEquals(1, polls.size());
        assertEquals(List.of((long) AmbeoApiConstants.EVENT_POLL_IDLE_DELAY_SECONDS), delays);
        delayedTasks.removeFirst().run();
        assertEquals(2, polls.size());
        verify(client, times(1)).createEventQueue(AmbeoModel.MAX);
    }

    @Test
    void eventsAreDeliveredBeforeTheNextPoll() {
        List<Integer> pollsAtDelivery = new ArrayList<>();
        AmbeoEventQueue orderedQueue = new AmbeoEventQueue(client, AmbeoModel.MAX, scheduler,
                event -> pollsAtDelivery.add(polls.size()));
        orderedQueue.start();
        runTasks();

        polls.getLast().complete(List.of(new AmbeoEvent.Volume(20), new AmbeoEvent.Volume(21)));
        runTasks();

        assertEquals(List.of(1, 1), pollsAtDelivery);
        assertEquals(2, polls.size());
    }

    @Test
    void failingListenerDoesNotEndPolling() {
        AmbeoEventQueue failingQueue = new AmbeoEventQueue(client, AmbeoModel.MAX, scheduler, event -> {
            throw new IllegalStateException("test");
        });
        failingQueue.start();
        runTasks();

        polls.getLast().complete(List.of(new AmbeoEvent.Volume(20)));
        runTasks();

        assertEquals(2, polls.size());
    }

    @Test
    void stopDuringDeliveryDropsRemainingEvents() {
        List<AmbeoEvent> delivered = new ArrayList<>();
        AmbeoEventQueue[] holder = new AmbeoEventQueue[1];
        AmbeoEventQueue stoppedQueue = new AmbeoEventQueue(client, AmbeoModel.MAX, scheduler, event -> {
            delivered.add(event);
            holder[0].stop();
        });
        holder[0] = stoppedQueue;
        stoppedQueue.start();
        runTasks();

        polls.getLast().complete(List.of(new AmbeoEvent.Volume(20), new AmbeoEvent.Volume(21)));
        runTasks();

        assertEquals(1, delivered.size());
        assertEquals(1, polls.size());
        assertTrue(delayedTasks.isEmpty());
    }

    @Test
    void stopCancelsPollAndDeliversNoMoreEvents() {
        queue.start();
        runTasks();
        CompletableFuture<List<AmbeoEvent>> poll = polls.getLast();

        queue.stop();
        poll.complete(List.of(new AmbeoEvent.Mute(true)));
        runTasks();

        assertTrue(poll.isCancelled());
        assertTrue(received.isEmpty());
        assertEquals(1, polls.size());
    }

    @Test
    void stoppedQueueCannotBeStartedAgain() {
        queue.stop();
        queue.start();
        runTasks();

        assertTrue(polls.isEmpty());
        verifyNoInteractions(client);
    }

    private void runTasks() {
        while (!tasks.isEmpty()) {
            tasks.removeFirst().run();
        }
    }
}
