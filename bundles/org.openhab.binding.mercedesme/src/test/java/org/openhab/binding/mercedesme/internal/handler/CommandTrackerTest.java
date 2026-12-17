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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.api.CommandWriteListener;
import org.openhab.binding.mercedesme.internal.handler.CommandTracker.Outcome;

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
    private static final int ACKED = 7;
    private static final int PROCESSING = 3;
    private static final int FINISHED = CommandTracker.STATE_FINISHED;
    private static final int FAILED = CommandTracker.STATE_FAILED;
    private static final String PENDING_A = "req-A:pending:-";
    private static final String PENDING_B = "req-B:pending:-";
    private static final String OK = "-:ok:-";
    private static final String TIMEOUT = "-:timeout:-";
    private static final String NO_CONNECTION = "-:no-connection:-";

    private final ManualScheduler scheduler = new ManualScheduler();
    private final List<Outcome> published = new ArrayList<>();
    private final Object monitor = new Object();
    private CommandTracker tracker = newTracker(published::add);

    private CommandTracker newTracker(Consumer<Outcome> publisher) {
        return new CommandTracker(scheduler.executor, scheduler::nanoTime, () -> "VIN", monitor, publisher);
    }

    /** Published outcomes as {@code id:result:error}, {@code -} for a missing id or error. */
    private void assertOutcomes(String... expected) {
        List<String> actual = published.stream().map(o -> Objects.toString(o.requestId(), "-") + ":"
                + o.result().value() + ":" + Objects.toString(o.errorText(), "-")).toList();
        assertEquals(List.of(expected), actual);
    }

    private CommandWriteListener record(String requestId) {
        CommandWriteListener listener = tracker.record(tracker.lifecycle(), requestId, TYPE);
        assertNotNull(listener, "record refused for " + requestId);
        return listener;
    }

    private CommandWriteListener recordWritten(String requestId) {
        CommandWriteListener listener = record(requestId);
        listener.onWritten();
        return listener;
    }

    private void status(long process, String requestId, int state) {
        tracker.onStatus(process, requestId, state, "");
    }

    private void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    /** Runs a scheduled task as if the real scheduler had started it just before the cancel arrived. */
    private void runScheduled(int index) {
        scheduler.scheduledRunnables().get(index).run();
    }

    @Test
    void whenNewerCommandIsRecordedThenStatusesAndLimitsOfTheOlderOneAreIgnored() {
        recordWritten(REQ_A);
        record(REQ_B);
        assertEquals(2, scheduler.pendingTasks(), "only the limits of the newer command are left");

        status(PROCESS_A, REQ_A, FINISHED);
        advance(1000);

        assertOutcomes(PENDING_A, PENDING_B, NO_CONNECTION);
    }

    @Test
    void whenProcessRunsThroughAllStatesThenResultIsPublishedOnceAtTheEnd() {
        recordWritten(REQ_A);

        status(PROCESS_A, REQ_A, ACKED);
        for (int state : new int[] { 1, 2, 12, 4, PROCESSING }) {
            status(PROCESS_A, "", state);
        }
        assertOutcomes(PENDING_A);
        status(PROCESS_A, "", FINISHED);

        assertOutcomes(PENDING_A, OK);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "E-1: first message" })
    void whenProcessFailsThenFailedCarriesTheTextIfThereIsOne(String text) {
        recordWritten(REQ_A);
        status(PROCESS_A, REQ_A, ACKED);

        tracker.onStatus(PROCESS_A, "", FAILED, text);

        assertOutcomes(PENDING_A, "-:failed:" + (text.isEmpty() ? "-" : text));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void whenSeveralProcessesAreDeliveredThenOrderDoesNotChangeTheLink(boolean ownProcessFirst) {
        recordWritten(REQ_A);

        if (ownProcessFirst) {
            status(PROCESS_A, REQ_A, ACKED);
            status(PROCESS_OTHER, "", FINISHED);
        } else {
            status(PROCESS_OTHER, "", FINISHED);
            status(PROCESS_A, REQ_A, ACKED);
        }

        assertOutcomes(PENDING_A);
    }

    @Test
    void whenStatusesArriveAfterTheEndThenTheResultStays() {
        CommandWriteListener listener = recordWritten(REQ_A);
        tracker.onStatus(PROCESS_A, REQ_A, FAILED, "E-1: first message");

        status(PROCESS_A, "", FAILED);
        status(PROCESS_A, "", FINISHED);
        status(PROCESS_A, "", PROCESSING);
        listener.onNotWritten();

        assertOutcomes(PENDING_A, "-:failed:E-1: first message");
    }

    @Test
    void whenNoStatusArrivesWithin30SecondsAfterTheWriteThenCommandTimesOut() {
        recordWritten(REQ_A);

        scheduler.advance(Duration.ofSeconds(30).minusMillis(1));
        assertOutcomes(PENDING_A);
        scheduler.advance(Duration.ofMillis(1));

        assertOutcomes(PENDING_A, TIMEOUT);
    }

    @Test
    void whenStatusArrivesBeforeTheWriteIsReportedThenTheWriteArmsNoAcknowledgementLimit() {
        CommandWriteListener listener = record(REQ_A);
        status(PROCESS_A, REQ_A, ACKED);

        listener.onWritten();
        advance(120);

        assertOutcomes(PENDING_A);
    }

    @Test
    void whenProcessStopsEarlyThenCommandTimesOutAfter600SecondsAfterRecording() {
        recordWritten(REQ_A);
        status(PROCESS_A, REQ_A, ACKED);
        status(PROCESS_A, "", PROCESSING);

        advance(599);
        assertOutcomes(PENDING_A);
        advance(1);

        assertOutcomes(PENDING_A, TIMEOUT);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void whenMessageCannotBeWrittenThenNoConnection(boolean claimed) {
        CommandWriteListener listener = record(REQ_A);
        if (claimed) {
            listener.beforeWrite();
        }

        listener.onNotWritten();
        advance(1000);

        assertOutcomes(PENDING_A, NO_CONNECTION);
    }

    @Test
    void whenMessageIsNeverWrittenThenNoConnectionAfter120Seconds() {
        record(REQ_A);

        advance(119);
        assertOutcomes(PENDING_A);
        advance(1);

        assertOutcomes(PENDING_A, NO_CONNECTION);
    }

    @ParameterizedTest
    @ValueSource(strings = { "written", "acknowledged" })
    void whenWriteErrorArrivesAfterTheWriteOrAStatusThenItIsIgnored(String before) {
        CommandWriteListener listener = record(REQ_A);
        if ("written".equals(before)) {
            listener.onWritten();
        } else {
            status(PROCESS_A, REQ_A, ACKED);
        }

        listener.onNotWritten();

        assertOutcomes(PENDING_A);
    }

    @Test
    void whenWriteIsClaimedBeforeTheLimitThenTheLimitDoesNotEndTheCommand() {
        CommandWriteListener listener = record(REQ_A);
        advance(119);
        assertTrue(listener.beforeWrite());
        assertEquals(1, scheduler.pendingTasks(), "the claim stops the unwritten limit");

        advance(1);
        listener.onWritten();

        assertOutcomes(PENDING_A);
    }

    @ParameterizedTest
    @ValueSource(strings = { "claimed", "written", "acknowledged" })
    void whenUnwrittenLimitTaskIsAlreadyRunningWhenTheCommandProgressesThenTheCommandDoesNotEnd(String progress) {
        CommandWriteListener listener = record(REQ_A);
        switch (progress) {
            case "claimed" -> listener.beforeWrite();
            case "written" -> listener.onWritten();
            default -> status(PROCESS_A, REQ_A, ACKED);
        }

        runScheduled(0);

        assertOutcomes(PENDING_A);
    }

    @Test
    void whenUnwrittenLimitTaskRunsEarlyThenTheMessageIsNotWritten() {
        CommandWriteListener listener = record(REQ_A);
        runScheduled(0);

        assertFalse(listener.beforeWrite());
        assertOutcomes(PENDING_A, NO_CONNECTION);
    }

    @ParameterizedTest
    @CsvSource({ "false, 119, true", "false, 120, false", "true, 119, true", "true, 120, false" })
    void whenMessageIsQueuedThenItIsWrittenOnlyBefore120Seconds(boolean replaced, int seconds, boolean mayWrite) {
        CommandWriteListener listener = record(REQ_A);
        if (replaced) {
            // a replaced command has no limit of its own, only its age
            record(REQ_B);
        }
        advance(seconds);

        assertEquals(mayWrite, listener.beforeWrite());
    }

    @Test
    void whenLifecycleIsOverThenTheCommandIsNotRecorded() {
        long before = tracker.lifecycle();
        tracker.close();
        long whileClosed = tracker.lifecycle();
        assertNull(tracker.record(whileClosed, REQ_A, TYPE), "closed");
        tracker.open();

        assertNull(tracker.record(before, REQ_A, TYPE), "captured before the close");
        assertNull(tracker.record(whileClosed, REQ_A, TYPE), "captured while closed");
        assertOutcomes();
    }

    @Test
    void whenTheCommandHasEndedThenItsQueuedMessageIsNotWritten() {
        CommandWriteListener listener = record(REQ_A);
        status(PROCESS_A, REQ_A, FINISHED);

        assertFalse(listener.beforeWrite());
    }

    @Test
    void whenCommandIsPendingThenItIsDiscardedOnlyAfter120SecondsAndCheckingChangesNothing() {
        CommandWriteListener listener = record(REQ_A);
        advance(119);
        assertFalse(listener.isDiscarded());

        advance(1);

        assertTrue(listener.isDiscarded());
        assertOutcomes(PENDING_A, NO_CONNECTION);
    }

    @Test
    void whenTrackerIsClosedThenTheMessageIsDiscardedAndLimitsAndLaterEventsAreIgnored() {
        CommandWriteListener listener = record(REQ_A);

        tracker.close();
        advance(1000);
        status(PROCESS_A, REQ_A, FINISHED);
        listener.onNotWritten();

        assertTrue(listener.isDiscarded());
        assertFalse(listener.beforeWrite());
        assertOutcomes(PENDING_A);
    }

    @Test
    void whenTrackerIsOpenedAgainThenOnlyMessagesOfTheNewLifecycleAreWritten() {
        CommandWriteListener older = record(REQ_A);
        tracker.close();
        tracker.open();
        CommandWriteListener newer = record(REQ_B);

        assertFalse(older.beforeWrite());
        assertTrue(newer.beforeWrite());
    }

    @Test
    void whenOpenIsCalledOnAnOpenTrackerThenTheCurrentCommandStaysValid() {
        CommandWriteListener listener = record(REQ_A);

        tracker.open();

        assertTrue(listener.beforeWrite());
        assertNotNull(tracker.record(tracker.lifecycle(), REQ_B, TYPE));
    }
}
