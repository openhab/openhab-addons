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

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mercedesme.internal.api.CommandWriteListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Acp.VehicleAPI.CommandState;

/**
 * {@link CommandTracker} keeps the last command of one vehicle, ends it by status, write result or time limit and
 * hands the outcome to a publisher in the order of the decisions.
 *
 * <p>
 * Decisions are made under the leaf lock {@code lock}, which never covers a call out. Outcomes are delivered under
 * {@code deliveryMonitor} (the handler monitor, which the framework holds anyway while it takes a state update). A
 * command is identified by its {@link Entry} object, so a late event of a replaced or closed command finds that
 * its entry is no longer current and does nothing. Time limits never read the clock, so an early or late timer cannot
 * decide a result. Only the check before a write compares the monotonic age of a command with the unwritten limit,
 * because a replaced command has no timer any more; that check drops a message but never decides a result.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
final class CommandTracker {

    enum Result {
        PENDING("pending"),
        OK("ok"),
        FAILED("failed"),
        TIMEOUT("timeout"),
        NO_CONNECTION("no-connection");

        private final String value;

        Result(String value) {
            this.value = value;
        }

        String value() {
            return value;
        }
    }

    /** One publication: {@code cmd-error}, then {@code cmd-result}, then {@code cmd-id} if a request id is set. */
    record Outcome(long epoch, @Nullable String requestId, Result result, @Nullable String errorText) {
    }

    static final Duration ACKNOWLEDGEMENT_LIMIT = Duration.ofSeconds(30);
    static final Duration UNWRITTEN_LIMIT = Duration.ofSeconds(120);
    static final Duration OVERALL_LIMIT = Duration.ofSeconds(600);
    static final int STATE_FINISHED = CommandState.FINISHED_VALUE;
    static final int STATE_FAILED = CommandState.FAILED_VALUE;

    private enum Limit {
        UNWRITTEN(UNWRITTEN_LIMIT),
        ACKNOWLEDGEMENT(ACKNOWLEDGEMENT_LIMIT),
        OVERALL(OVERALL_LIMIT);

        private final Duration duration;

        Limit(Duration duration) {
            this.duration = duration;
        }
    }

    /** State of one command; all fields are guarded by {@code lock}. */
    private static final class Entry {
        final String requestId;
        final String commandType;
        final long recordedNanos;
        final long epoch;
        boolean linked;
        long processId;
        // handed to the connection, so the unwritten limit no longer applies
        boolean claimed;
        boolean written;
        boolean acknowledged;
        @Nullable
        Result result;
        final Map<Limit, ScheduledFuture<?>> futures = new EnumMap<>(Limit.class);

        Entry(String requestId, String commandType, long recordedNanos, long epoch) {
            this.requestId = requestId;
            this.commandType = commandType;
            this.recordedNanos = recordedNanos;
            this.epoch = epoch;
        }
    }

    /** What to log after the end of a command, collected under the lock. */
    private record Ended(String requestId, String commandType, Result result, long millis, boolean written,
            @Nullable Long processId) {
    }

    private final Logger logger = LoggerFactory.getLogger(CommandTracker.class);
    private final ScheduledExecutorService timers;
    // monotonic, so a change of the system time cannot shorten or extend a limit
    private final LongSupplier nanoTime;
    private final Supplier<String> vehicleLabel;
    private final Object deliveryMonitor;
    private final Consumer<Outcome> publisher;

    private final Object lock = new Object();
    private @Nullable Entry current;
    private long epoch;
    private boolean closed;
    private final Queue<Outcome> outbox = new ArrayDeque<>();
    // guarded by deliveryMonitor
    private boolean delivering;

    CommandTracker(ScheduledExecutorService timers, LongSupplier nanoTime, Supplier<String> vehicleLabel,
            Object deliveryMonitor, Consumer<Outcome> publisher) {
        this.timers = timers;
        this.nanoTime = nanoTime;
        this.vehicleLabel = vehicleLabel;
        this.deliveryMonitor = deliveryMonitor;
        this.publisher = publisher;
    }

    /** @return the current lifecycle, to be captured before the account a command is sent through */
    long lifecycle() {
        synchronized (lock) {
            return epoch;
        }
    }

    /** Starts a new lifecycle after {@link #close()}; does nothing while the tracker is open. */
    void open() {
        synchronized (lock) {
            if (closed) {
                closed = false;
                epoch++;
            }
        }
    }

    /**
     * Records a command that is about to be sent, replaces the last command and publishes {@code pending} and the
     * request id before it returns (unless called from a delivery on this thread).
     *
     * @param lifecycle value of {@link #lifecycle()} captured together with the account
     * @return listener to hand to the connection together with the message, or null if the tracker is closed or the
     *         lifecycle is over; then nothing is recorded
     */
    @Nullable
    CommandWriteListener record(long lifecycle, String requestId, String commandType) {
        long recordedNanos = nanoTime.getAsLong();
        @Nullable
        Entry entry = null;
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        @Nullable
        String replacedId = null;
        synchronized (lock) {
            if (!closed && lifecycle == epoch) {
                entry = new Entry(requestId, commandType, recordedNanos, epoch);
                Entry replaced = current;
                if (replaced != null) {
                    if (replaced.result == null) {
                        replacedId = replaced.requestId;
                    }
                    takeFutures(replaced, toCancel);
                }
                current = entry;
                outbox.add(new Outcome(epoch, requestId, Result.PENDING, null));
            }
        }
        if (entry == null) {
            logger.debug("{} command {} type {} not recorded, the handler was disposed", vehicleLabel.get(), requestId,
                    commandType);
            return null;
        }
        cancel(toCancel);
        logger.debug("{} command {} type {} recorded", vehicleLabel.get(), requestId, commandType);
        if (replacedId != null) {
            logger.debug("{} command {} replaced by {}, result at that moment: {}", vehicleLabel.get(), replacedId,
                    requestId, Result.PENDING.value());
        }
        arm(entry, Limit.UNWRITTEN);
        arm(entry, Limit.OVERALL);
        deliverPending();
        return new WriteListener(entry);
    }

    /**
     * Processes one decodable command status.
     *
     * @param processId key under which the vehicle service delivered the status
     * @param requestId request id of the status, only used to link the first status of a process
     * @param state command state number
     * @param errorText error text, already shortened, empty if none; used only for state 6
     */
    void onStatus(long processId, String requestId, int state, String errorText) {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        @Nullable
        Ended ended = null;
        @Nullable
        String ownRequestId = null;
        boolean linkedNow = false;
        boolean late = false;
        boolean unmatched = false;
        Result lateResult = Result.PENDING;
        synchronized (lock) {
            Entry entry = current;
            if (entry == null) {
                return;
            }
            if (!entry.linked) {
                if (entry.requestId.equals(requestId)) {
                    entry.linked = true;
                    entry.processId = processId;
                    linkedNow = true;
                    ownRequestId = entry.requestId;
                } else {
                    unmatched = entry.result == null;
                }
            } else if (entry.processId != processId) {
                unmatched = entry.result == null;
            }
            if (entry.linked && entry.processId == processId) {
                Result result = entry.result;
                if (result != null) {
                    late = true;
                    lateResult = result;
                } else {
                    entry.acknowledged = true;
                    takeFuture(entry, Limit.UNWRITTEN, toCancel);
                    takeFuture(entry, Limit.ACKNOWLEDGEMENT, toCancel);
                    if (state == STATE_FINISHED) {
                        ended = endLocked(entry, Result.OK, null, toCancel);
                    } else if (state == STATE_FAILED) {
                        ended = endLocked(entry, Result.FAILED, errorText.isEmpty() ? null : errorText, toCancel);
                    }
                }
            }
        }
        cancel(toCancel);
        if (linkedNow) {
            logger.debug("{} command {} linked to process {}", vehicleLabel.get(), ownRequestId, processId);
        }
        if (late) {
            logger.debug("{} late status of process {} state {} after the end of its command ({})", vehicleLabel.get(),
                    processId, state, lateResult.value());
        }
        if (unmatched) {
            logger.debug("{} status of process {} state {} does not belong to the pending command", vehicleLabel.get(),
                    processId, state);
        }
        if (ended != null) {
            logEnded(ended);
            deliverPending();
        }
    }

    /**
     * Forgets the last command and drops everything that is not yet delivered. Call it while holding the delivery
     * monitor, so that no outcome of the old epoch is published after it returns. Idempotent; the tracker records
     * nothing until {@link #open()}.
     */
    void close() {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        synchronized (lock) {
            Entry entry = current;
            current = null;
            closed = true;
            epoch++;
            outbox.clear();
            if (entry != null) {
                takeFutures(entry, toCancel);
            }
        }
        cancel(toCancel);
    }

    /** Decides whether a queued message may still be written; an accepted write stops the unwritten limit. */
    private boolean claimWrite(Entry entry) {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        @Nullable
        String refusal = null;
        synchronized (lock) {
            refusal = refusalLocked(entry);
            if (refusal == null) {
                entry.claimed = true;
                takeFuture(entry, Limit.UNWRITTEN, toCancel);
            }
        }
        cancel(toCancel);
        if (refusal != null) {
            logger.debug("{} command {} type {} dropped from the queue: {}", vehicleLabel.get(), entry.requestId,
                    entry.commandType, refusal);
            return false;
        }
        return true;
    }

    private boolean isDiscarded(Entry entry) {
        synchronized (lock) {
            return refusalLocked(entry) != null;
        }
    }

    /** Must be called with {@code lock} held; null if the message of the entry may still be written. */
    private @Nullable String refusalLocked(Entry entry) {
        Result result = entry.result;
        if (entry.epoch != epoch) {
            return "tracker closed";
        } else if (result != null) {
            return "already ended " + result.value();
        } else if (nanoTime.getAsLong() - entry.recordedNanos >= UNWRITTEN_LIMIT.toNanos()) {
            return "not written within " + UNWRITTEN_LIMIT.toSeconds() + " s";
        }
        return null;
    }

    private void written(Entry entry) {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        boolean armAcknowledgement;
        synchronized (lock) {
            if (!isCurrent(entry) || entry.result != null || entry.written) {
                return;
            }
            entry.written = true;
            takeFuture(entry, Limit.UNWRITTEN, toCancel);
            armAcknowledgement = !entry.acknowledged;
        }
        cancel(toCancel);
        if (armAcknowledgement) {
            arm(entry, Limit.ACKNOWLEDGEMENT);
        }
    }

    private void notWritten(Entry entry) {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        @Nullable
        Ended ended;
        synchronized (lock) {
            if (!isCurrent(entry) || entry.result != null || entry.written || entry.acknowledged) {
                return;
            }
            ended = endLocked(entry, Result.NO_CONNECTION, null, toCancel);
        }
        cancel(toCancel);
        logEnded(ended);
        deliverPending();
    }

    private void onLimit(Entry entry, Limit limit) {
        List<ScheduledFuture<?>> toCancel = new ArrayList<>();
        @Nullable
        Ended ended = null;
        synchronized (lock) {
            if (!isCurrent(entry) || entry.result != null) {
                return;
            }
            switch (limit) {
                case UNWRITTEN:
                    if (!entry.claimed && !entry.written && !entry.acknowledged) {
                        ended = endLocked(entry, Result.NO_CONNECTION, null, toCancel);
                    }
                    break;
                case ACKNOWLEDGEMENT:
                    if (!entry.acknowledged) {
                        ended = endLocked(entry, Result.TIMEOUT, null, toCancel);
                    }
                    break;
                case OVERALL:
                    ended = endLocked(entry, Result.TIMEOUT, null, toCancel);
                    break;
            }
        }
        cancel(toCancel);
        if (ended != null) {
            logEnded(ended);
            deliverPending();
        }
    }

    /** Entry does not override equals, so this is identity: the entry object is the generation of a command. */
    private boolean isCurrent(Entry entry) {
        return entry.equals(current);
    }

    /** Must be called with {@code lock} held and only for a pending entry that is current. */
    private Ended endLocked(Entry entry, Result result, @Nullable String errorText, List<ScheduledFuture<?>> toCancel) {
        entry.result = result;
        outbox.add(new Outcome(epoch, null, result, errorText));
        takeFutures(entry, toCancel);
        return new Ended(entry.requestId, entry.commandType, result,
                TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - entry.recordedNanos), entry.written,
                entry.linked ? Long.valueOf(entry.processId) : null);
    }

    /** Schedules a limit outside the lock and keeps the future only while the limit is still wanted. */
    private void arm(Entry entry, Limit limit) {
        ScheduledFuture<?> future = timers.schedule(() -> onLimit(entry, limit), limit.duration.toMillis(),
                TimeUnit.MILLISECONDS);
        boolean keep;
        synchronized (lock) {
            keep = isCurrent(entry) && entry.result == null && !entry.futures.containsKey(limit) && switch (limit) {
                case UNWRITTEN -> !entry.claimed && !entry.written && !entry.acknowledged;
                case ACKNOWLEDGEMENT -> entry.written && !entry.acknowledged;
                case OVERALL -> true;
            };
            if (keep) {
                entry.futures.put(limit, future);
            }
        }
        if (!keep) {
            future.cancel(false);
        }
    }

    private void takeFuture(Entry entry, Limit limit, List<ScheduledFuture<?>> toCancel) {
        ScheduledFuture<?> future = entry.futures.remove(limit);
        if (future != null) {
            toCancel.add(future);
        }
    }

    private void takeFutures(Entry entry, List<ScheduledFuture<?>> toCancel) {
        toCancel.addAll(entry.futures.values());
        entry.futures.clear();
    }

    private void cancel(List<ScheduledFuture<?>> futures) {
        futures.forEach(future -> future.cancel(false));
    }

    private void logEnded(Ended ended) {
        logger.debug("{} command {} type {} ended {} after {} ms, written {}, process {}", vehicleLabel.get(),
                ended.requestId(), ended.commandType(), ended.result().value(), ended.millis(), ended.written(),
                ended.processId());
    }

    /** Delivers queued outcomes in queue order; a nested call from a publisher is left to the outer loop. */
    private void deliverPending() {
        synchronized (deliveryMonitor) {
            if (delivering) {
                return;
            }
            delivering = true;
            try {
                @Nullable
                Outcome outcome;
                while ((outcome = pollCurrent()) != null) {
                    publisher.accept(outcome);
                }
            } finally {
                delivering = false;
            }
        }
    }

    private @Nullable Outcome pollCurrent() {
        synchronized (lock) {
            Outcome outcome;
            while ((outcome = outbox.poll()) != null) {
                if (outcome.epoch() == epoch) {
                    return outcome;
                }
            }
            return null;
        }
    }

    private final class WriteListener implements CommandWriteListener {
        private final Entry entry;

        WriteListener(Entry entry) {
            this.entry = entry;
        }

        @Override
        public boolean beforeWrite() {
            return claimWrite(entry);
        }

        @Override
        public boolean isDiscarded() {
            return CommandTracker.this.isDiscarded(entry);
        }

        @Override
        public void onWritten() {
            written(entry);
        }

        @Override
        public void onNotWritten() {
            notWritten(entry);
        }
    }
}
