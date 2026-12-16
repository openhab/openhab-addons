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
package org.openhab.binding.mercedesme.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.api.CommandWriteListener;
import org.openhab.binding.mercedesme.internal.handler.CommandTracker.Outcome;
import org.openhab.binding.mercedesme.internal.handler.CommandTracker.Result;

/**
 * {@link CommandTrackerTest} checks the state machine, the time limits and the order of the published outcomes of
 * {@link CommandTracker} without a handler. All ids, process numbers and texts are placeholders.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class CommandTrackerTest {
    private static final String TYPE = "TEST_COMMAND";
    private static final String REQ_A = "req-A";
    private static final String REQ_B = "req-B";
    private static final long PROCESS_A = 100;
    private static final long PROCESS_OTHER = 200;
    private static final int STATE_ACKED = 7;
    private static final int STATE_PROCESSING = 3;
    private static final int STATE_FINISHED = CommandTracker.STATE_FINISHED;
    private static final int STATE_FAILED = CommandTracker.STATE_FAILED;
    private static final String NO_TEXT = "";

    private final ManualClock clock = new ManualClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final List<Outcome> published = new ArrayList<>();
    private final Object monitor = new Object();
    private CommandTracker tracker = newTracker(published::add);

    private CommandTracker newTracker(Consumer<Outcome> publisher) {
        return new CommandTracker(scheduler, clock, () -> "VIN", monitor, publisher);
    }

    /** Outcomes as {@code id:result:error} with {@code -} for a missing id or error. */
    private List<String> outcomes() {
        List<String> result = new ArrayList<>();
        for (Outcome outcome : published) {
            String id = outcome.requestId();
            String error = outcome.errorText();
            result.add((id != null ? id : "-") + ":" + outcome.result().value() + ":" + (error != null ? error : "-"));
        }
        return result;
    }

    private CommandWriteListener recordWritten(String requestId) {
        CommandWriteListener listener = tracker.record(requestId, TYPE);
        listener.onWritten();
        return listener;
    }

    private void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    // ---- Recording of commands

    @Test
    void whenCommandIsRecordedThenPendingAndIdArePublishedInOneBatch() {
        tracker.record(REQ_A, TYPE);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenCommandIsRecordedThenLimitsForNoWriteAndOverallAreArmed() {
        tracker.record(REQ_A, TYPE);

        assertEquals(2, scheduler.pendingTasks());
    }

    @Test
    void whenTwoCommandsAreRecordedThenEachPublishesItsOwnId() {
        tracker.record(REQ_A, TYPE);
        tracker.record(REQ_B, TYPE);

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes());
    }

    // ---- Result of a command from its statuses

    @Test
    void whenProcessRunsThroughAllStatesThenResultIsPublishedExactlyTwice() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        for (int state : new int[] { 1, 2, 12, 4, 3 }) {
            tracker.onStatus(PROCESS_A, "", state, NO_TEXT);
        }
        assertEquals(List.of("req-A:pending:-"), outcomes(), "pending after the first six statuses");
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenProcessFailsWithoutTextThenFailedWithoutError() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FAILED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:failed:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenProcessFailsWithTextThenFailedCarriesTheText() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FAILED, "E-1: first message");

        assertEquals(List.of("req-A:pending:-", "-:failed:E-1: first message"), outcomes());
    }

    @Test
    void whenEndStateIsFinishedWithTextThenOkWithoutError() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, "E-1: first message");

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenNonFinalStatusCarriesTextThenCommandStaysPending() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_PROCESSING, "E-1: first message");

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenFirstStatusAlreadyHasAnEndStateThenCommandEndsAtOnce() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    // ---- Matching statuses to the command

    @Test
    void whenFirstStatusLinksProcessThenLaterStatusWithoutRequestIdIsMatched() {
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals("-:ok:-", outcomes().get(1));
    }

    @Test
    void whenStatusesOfForeignProcessArriveThenNothingChanges() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        tracker.onStatus(PROCESS_OTHER, "req-X", STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_OTHER, "", STATE_PROCESSING, NO_TEXT);
        tracker.onStatus(PROCESS_OTHER, "", STATE_FAILED, "E-9: other message");

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenNothingWasRecordedThenStatusIsIgnored() {
        tracker.onStatus(PROCESS_OTHER, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of(), outcomes());
    }

    @Test
    void whenStatusCarriesRequestIdOfReplacedCommandThenItIsIgnored() {
        recordWritten(REQ_A);
        tracker.record(REQ_B, TYPE);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes());
    }

    @Test
    void whenSameEndStatusIsDeliveredTwiceThenResultIsPublishedOnce() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenNonFinalStatusArrivesAfterTheEndThenResultStays() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        tracker.onStatus(PROCESS_A, "", STATE_PROCESSING, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenSecondEndStateArrivesThenFirstEndStaysFinal() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FAILED, "E-1: first message");

        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:failed:E-1: first message"), outcomes());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenSeveralProcessesAreDeliveredThenOrderDoesNotChangeTheLink(boolean ownProcessFirst) {
        recordWritten(REQ_A);

        if (ownProcessFirst) {
            tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
            tracker.onStatus(PROCESS_OTHER, "", STATE_FINISHED, NO_TEXT);
        } else {
            tracker.onStatus(PROCESS_OTHER, "", STATE_FINISHED, NO_TEXT);
            tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        }

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenSecondProcessCarriesTheRequestIdThenItIsNotLinked() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        tracker.onStatus(PROCESS_OTHER, REQ_A, STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenFirstStatusArrivesAfterTheEndThenItLinksButPublishesNothing() {
        recordWritten(REQ_A);
        advance(30);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
    }

    // ---- Acknowledgement limit

    @Test
    void whenNoStatusArrivesWithin30SecondsAfterTheWriteThenCommandTimesOut() {
        recordWritten(REQ_A);

        scheduler.advance(Duration.ofSeconds(30).minusMillis(1));
        assertEquals(List.of("req-A:pending:-"), outcomes(), "still pending just before the limit");
        scheduler.advance(Duration.ofMillis(1));

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenFirstStatusArrivesAt29SecondsThenCommandIsAcknowledged() {
        recordWritten(REQ_A);
        advance(29);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(2);

        assertEquals(List.of("req-A:pending:-"), outcomes());
        assertEquals(1, scheduler.pendingTasks(), "only the overall limit is left");
    }

    @Test
    void whenCommandIsWrittenLateThenAcknowledgementLimitCountsFromTheWrite() {
        tracker.record(REQ_A, TYPE).onWritten();
        // second command: written 25 seconds after recording
        CommandWriteListener listener = tracker.record(REQ_B, TYPE);
        advance(25);
        listener.onWritten();

        advance(29);
        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes(),
                "54 seconds after recording but only 29 after the write");
        advance(1);

        assertEquals("-:timeout:-", outcomes().get(2));
    }

    @Test
    void whenStatusArrivesBeforeTheWriteIsReportedThenTheWriteArmsNoAcknowledgementLimit() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        listener.onWritten();

        assertEquals(1, scheduler.pendingTasks(), "only the overall limit is left");
        advance(120);
        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenWriteIsReportedTwiceThenAcknowledgementLimitIsArmedOnce() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);

        listener.onWritten();
        listener.onWritten();

        assertEquals(2, scheduler.pendingTasks(), "acknowledgement and overall limit");
    }

    @Test
    void whenCommandTimesOutThenNoRetryOrSecondPublicationFollows() {
        recordWritten(REQ_A);

        advance(1000);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    // ---- Overall limit

    @ParameterizedTest
    @ValueSource(ints = { 2, 3 })
    void whenProcessStopsInAnEarlyStateThenItStaysPendingUntil600Seconds(int lastState) {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", 1, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", lastState, NO_TEXT);

        advance(120);
        assertEquals(List.of("req-A:pending:-"), outcomes(), "pending 120 seconds after recording");
        advance(479);
        assertEquals(List.of("req-A:pending:-"), outcomes(), "pending 599 seconds after recording");
        advance(1);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenCommandWasSentToTheVehicleWithoutEndStateThenItStaysPendingUntil600Seconds() {
        recordWritten(REQ_A);
        for (int state : new int[] { 7, 1, 2, 12, 4, 3 }) {
            tracker.onStatus(PROCESS_A, state == 7 ? REQ_A : "", state, NO_TEXT);
        }

        advance(599);
        assertEquals(List.of("req-A:pending:-"), outcomes());
        advance(1);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
    }

    @Test
    void whenEndStateArrivesAt599SecondsThenNoTimeoutFollows() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(599);

        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);
        advance(1000);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenCommandFailedEarlyThenNoLimitPublishesAfterwards() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(14);
        tracker.onStatus(PROCESS_A, "", STATE_FAILED, NO_TEXT);

        advance(600);

        assertEquals(List.of("req-A:pending:-", "-:failed:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    // ---- No connection

    @Test
    void whenMessageCannotBeWrittenThenNoConnectionAndNoLimitRuns() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);

        listener.onNotWritten();

        assertEquals(List.of("req-A:pending:-", "-:no-connection:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
        advance(1000);
        assertEquals(2, published.size());
    }

    @Test
    void whenConnectionOpensLateThenCommandIsNeverNoConnection() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        advance(5);
        listener.onWritten();

        for (int state : new int[] { 7, 1, 2, 12, 4, 3 }) {
            tracker.onStatus(PROCESS_A, state == 7 ? REQ_A : "", state, NO_TEXT);
        }
        assertEquals(List.of("req-A:pending:-"), outcomes());
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenMessageIsNeverWrittenThenNoConnectionAfter120Seconds() {
        tracker.record(REQ_A, TYPE);

        advance(119);
        assertEquals(List.of("req-A:pending:-"), outcomes());
        advance(1);

        assertEquals(List.of("req-A:pending:-", "-:no-connection:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenWriteErrorArrivesAfterTheEndThenResultStays() {
        CommandWriteListener listener = recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);

        listener.onNotWritten();

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenWriteErrorArrivesAfterTheWriteThenItIsIgnored() {
        CommandWriteListener listener = recordWritten(REQ_A);

        listener.onNotWritten();

        assertEquals(List.of("req-A:pending:-"), outcomes());
        assertEquals(2, scheduler.pendingTasks(), "acknowledgement and overall limit still run");
    }

    @Test
    void whenWriteErrorArrivesAfterAStatusThenItIsIgnored() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        listener.onNotWritten();

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenConnectionOpensAfterTheNoConnectionResultThenTheMessageIsNotWritten() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        advance(120);

        boolean mayWrite = listener.beforeWrite();

        assertFalse(mayWrite);
        assertEquals(List.of("req-A:pending:-", "-:no-connection:-"), outcomes());
    }

    @Test
    void whenConnectionOpensWithin120SecondsThenTheMessageMayBeWritten() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        advance(119);

        assertTrue(listener.beforeWrite());
    }

    @Test
    void whenWriteIsClaimedBeforeTheLimitThenTheLimitDoesNotEndTheCommand() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        advance(119);
        listener.beforeWrite();

        advance(1);
        listener.onWritten();

        assertEquals(List.of("req-A:pending:-"), outcomes());
        assertEquals(2, scheduler.pendingTasks(), "acknowledgement and overall limit");
    }

    @Test
    void whenClaimedWriteFailsThenNoConnection() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        listener.beforeWrite();

        listener.onNotWritten();

        assertEquals(List.of("req-A:pending:-", "-:no-connection:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenClaimedWriteGetsNoCallbackThenTheOverallLimitEndsTheCommand() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        listener.beforeWrite();

        advance(600);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
    }

    @Test
    void whenStatusArrivesBeforeTheWriteThenNoConnectionLimitIsCancelled() {
        tracker.record(REQ_A, TYPE);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        advance(120);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    // ---- A newer command replaces the last command

    @Test
    void whenNewerCommandIsRecordedThenStatusesAndLimitsOfTheOlderOneAreIgnored() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(10);
        CommandWriteListener listener = tracker.record(REQ_B, TYPE);
        listener.onWritten();
        tracker.onStatus(PROCESS_OTHER, REQ_B, STATE_ACKED, NO_TEXT);

        tracker.onStatus(PROCESS_A, "", STATE_PROCESSING, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);
        advance(595);

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes(), "the limits of req-A are over");
        assertEquals(1, scheduler.pendingTasks(), "only the overall limit of req-B");
    }

    @Test
    void whenNewerCommandCompletesThenItsResultIsPublished() {
        recordWritten(REQ_A);
        recordWritten(REQ_B);

        tracker.onStatus(PROCESS_OTHER, REQ_B, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_OTHER, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenEndedCommandIsReplacedThenNewCommandStartsPending() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);

        tracker.record(REQ_B, TYPE);

        assertEquals(List.of("req-A:pending:-", "-:ok:-", "req-B:pending:-"), outcomes());
    }

    @Test
    void whenOlderMessageIsWrittenAfterReplacementThenNoLimitIsArmedForIt() {
        CommandWriteListener older = tracker.record(REQ_A, TYPE);
        tracker.record(REQ_B, TYPE);

        older.onWritten();
        older.onNotWritten();

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes());
        assertEquals(2, scheduler.pendingTasks(), "no write limit and overall limit of req-B");
    }

    @Test
    void whenReplacedCommandIsStillQueuedWithin120SecondsThenItMayBeWritten() {
        CommandWriteListener older = tracker.record(REQ_A, TYPE);
        tracker.record(REQ_B, TYPE);
        advance(119);

        assertTrue(older.beforeWrite());
    }

    @Test
    void whenReplacedCommandIsStillQueuedAfter120SecondsThenItIsNotWritten() {
        CommandWriteListener older = tracker.record(REQ_A, TYPE);
        advance(10);
        tracker.record(REQ_B, TYPE);
        advance(110);

        boolean mayWrite = older.beforeWrite();

        assertFalse(mayWrite, "the replaced command has no limit of its own");
        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes());
    }

    // ---- Lifecycle

    @Test
    void whenTrackerIsClosedThenLimitsAreCancelledAndNothingIsPublished() {
        recordWritten(REQ_A);

        tracker.close();
        advance(1000);

        assertEquals(List.of("req-A:pending:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenTrackerIsClosedThenStatusAndWriteResultAreIgnored() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        tracker.close();

        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);
        listener.onNotWritten();
        listener.onWritten();

        assertEquals(List.of("req-A:pending:-"), outcomes());
        assertEquals(0, scheduler.pendingTasks(), "no limit started");
    }

    @Test
    void whenTrackerIsClosedThenAQueuedMessageIsNotWritten() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);

        tracker.close();

        assertFalse(listener.beforeWrite());
    }

    @Test
    void whenTrackerIsUsedAgainAfterCloseThenAMessageOfTheOldEpochIsNotWritten() {
        CommandWriteListener older = tracker.record(REQ_A, TYPE);
        tracker.close();
        CommandWriteListener newer = tracker.record(REQ_B, TYPE);

        assertFalse(older.beforeWrite(), "old epoch");
        assertTrue(newer.beforeWrite(), "current epoch");
    }

    @Test
    void whenTrackerIsClosedTwiceThenNothingBreaks() {
        tracker.record(REQ_A, TYPE);

        tracker.close();
        tracker.close();

        assertEquals(0, scheduler.pendingTasks());
    }

    @Test
    void whenTrackerIsUsedAfterCloseThenOnlyTheNewCommandRuns() {
        recordWritten(REQ_A);
        tracker.close();

        tracker.record(REQ_B, TYPE);
        advance(120);

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-", "-:no-connection:-"), outcomes());
    }

    @Test
    void whenTrackerIsClosedDuringADeliveryThenQueuedOutcomesAreDropped() {
        List<Outcome> seen = new ArrayList<>();
        tracker = newTracker(outcome -> {
            seen.add(outcome);
            if (seen.size() == 1) {
                // queued behind the batch in progress, then dropped by the close
                tracker.record(REQ_B, TYPE);
                tracker.close();
            }
        });

        tracker.record(REQ_A, TYPE);

        assertEquals(1, seen.size());
        assertEquals(0, scheduler.pendingTasks());
    }

    // ---- Concurrent events end a command once

    /** The tasks of {@link #recordWritten} in scheduling order: no write limit, overall limit, acknowledgement. */
    private void runScheduled(int index) {
        scheduler.scheduledRunnables().get(index).run();
    }

    @Test
    @Timeout(60)
    void whenPublisherIsSlowThenOtherEventsOfTheTrackerAreNotHeldUp() throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        tracker = newTracker(outcome -> {
            published.add(outcome);
            if (outcome.result() == Result.OK) {
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        CommandWriteListener listener = recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        Thread ender = new Thread(() -> tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT), "ender");
        ender.setDaemon(true);
        Thread other = new Thread(() -> {
            // each of these decides under the tracker lock and publishes nothing, so none needs the delivery monitor
            tracker.onStatus(PROCESS_OTHER, "", STATE_PROCESSING, NO_TEXT);
            listener.onNotWritten();
            listener.onWritten();
        }, "other");
        other.setDaemon(true);

        try {
            ender.start();
            assertTrue(entered.await(10, TimeUnit.SECONDS), "delivery of the result started");
            other.start();
            other.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse(other.isAlive(), "events were held up by the publisher");
        } finally {
            release.countDown();
        }
        ender.join(TimeUnit.SECONDS.toMillis(10));

        assertFalse(ender.isAlive(), "ender finished");
        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenWriteLimitTaskIsAlreadyRunningWhenTheWriteIsReportedThenTheCommandDoesNotEnd() {
        recordWritten(REQ_A);

        runScheduled(0);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenWriteLimitTaskIsAlreadyRunningWhenTheWriteIsClaimedThenTheCommandDoesNotEnd() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        listener.beforeWrite();

        runScheduled(0);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenWriteLimitTaskRunsEarlyThenTheMessageIsNotWritten() {
        CommandWriteListener listener = tracker.record(REQ_A, TYPE);
        runScheduled(0);

        boolean mayWrite = listener.beforeWrite();

        assertFalse(mayWrite, "the command already ended no-connection");
        assertEquals(List.of("req-A:pending:-", "-:no-connection:-"), outcomes());
    }

    @Test
    void whenWriteLimitTaskIsAlreadyRunningWhenAStatusAcknowledgesThenTheCommandDoesNotEnd() {
        tracker.record(REQ_A, TYPE);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        runScheduled(0);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenAcknowledgementTaskIsAlreadyRunningWhenAStatusArrivesThenTheCommandDoesNotTimeOut() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);

        runScheduled(2);

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenAnyLimitTaskIsAlreadyRunningWhenTheCommandEndsThenTheEndStays() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        for (int i = 0; i < scheduler.scheduledRunnables().size(); i++) {
            runScheduled(i);
        }

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenLimitTasksOfAReplacedCommandAreAlreadyRunningThenTheyChangeNothing() {
        recordWritten(REQ_A);
        tracker.record(REQ_B, TYPE);

        for (int i = 0; i < 3; i++) {
            runScheduled(i);
        }

        assertEquals(List.of("req-A:pending:-", "req-B:pending:-"), outcomes());
    }

    @Test
    void whenLimitTasksAreAlreadyRunningWhenTheTrackerIsClosedThenTheyChangeNothing() {
        recordWritten(REQ_A);
        tracker.close();

        for (int i = 0; i < scheduler.scheduledRunnables().size(); i++) {
            runScheduled(i);
        }

        assertEquals(List.of("req-A:pending:-"), outcomes());
    }

    @Test
    void whenListenerSendsNextCommandFromAResultThenItsBatchFollowsDirectly() {
        tracker = newTracker(outcome -> {
            published.add(outcome);
            if (outcome.result() == Result.OK) {
                tracker.record(REQ_B, TYPE);
            }
        });
        recordWritten(REQ_A);

        tracker.onStatus(PROCESS_A, REQ_A, STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:ok:-", "req-B:pending:-"), outcomes());
    }

    @Test
    void whenStatusAndOverallLimitCompeteThenTheFirstDecisionWinsAndIsPublishedOnce() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(599);

        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);
        advance(1);

        assertEquals(List.of("req-A:pending:-", "-:ok:-"), outcomes());
    }

    @Test
    void whenOverallLimitFiresBeforeTheEndStatusThenTimeoutStays() {
        recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, STATE_ACKED, NO_TEXT);
        advance(600);

        tracker.onStatus(PROCESS_A, "", STATE_FINISHED, NO_TEXT);

        assertEquals(List.of("req-A:pending:-", "-:timeout:-"), outcomes());
    }
}
