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

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mielecloud.internal.webservice.exception.RequestBudgetExhaustedException;
import org.openhab.binding.mielecloud.internal.webservice.exception.TooManyRequestsException;

/**
 * Sends the commands of one thing in the order they arrive. A command the request budget does not let through yet is
 * scheduled again instead of blocking a thread. A command that cannot be sent within {@link #TIMEOUT} of its arrival
 * fails.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
final class CommandQueue {
    static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final ScheduledExecutorService scheduler;
    private final LongSupplier clock;
    /** The head is the command being sent or waiting. Guards itself and {@link #retry}. */
    private final Deque<PendingCommand> commands = new ArrayDeque<>();
    private @Nullable ScheduledFuture<?> retry;

    CommandQueue(ScheduledExecutorService scheduler) {
        this(scheduler, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    CommandQueue(ScheduledExecutorService scheduler, LongSupplier clock) {
        this.scheduler = scheduler;
        this.clock = clock;
    }

    void submit(Runnable action, Consumer<Exception> onError) {
        var command = new PendingCommand(action, onError, clock.getAsLong() + TIMEOUT.toMillis());
        synchronized (commands) {
            commands.add(command);
            if (commands.size() > 1) {
                return;
            }
        }
        scheduler.execute(() -> send(command));
    }

    /** Drops all commands that have not been sent. */
    void clear() {
        synchronized (commands) {
            commands.clear();
            ScheduledFuture<?> scheduled = retry;
            if (scheduled != null) {
                scheduled.cancel(false);
            }
        }
    }

    private void send(PendingCommand command) {
        synchronized (commands) {
            if (!command.equals(commands.peek())) {
                return;
            }
        }
        if (clock.getAsLong() > command.deadline) {
            command.onError.accept(new TooManyRequestsException("The command could not be sent in time.", null));
            sendNext(command);
            return;
        }
        try {
            command.action.run();
        } catch (RequestBudgetExhaustedException e) {
            long wait = Math.max(1, e.getWait().toMillis());
            if (clock.getAsLong() + wait <= command.deadline) {
                synchronized (commands) {
                    if (command.equals(commands.peek())) {
                        retry = scheduler.schedule(() -> send(command), wait, TimeUnit.MILLISECONDS);
                    }
                }
                return;
            }
            command.onError.accept(new TooManyRequestsException(String.valueOf(e.getMessage()),
                    Long.toString(e.getWait().toSeconds())));
        } catch (Exception e) {
            command.onError.accept(e);
        }
        sendNext(command);
    }

    private void sendNext(PendingCommand sent) {
        @Nullable
        PendingCommand next;
        synchronized (commands) {
            if (!sent.equals(commands.peek())) {
                return;
            }
            commands.poll();
            next = commands.peek();
        }
        if (next != null) {
            PendingCommand command = next;
            scheduler.execute(() -> send(command));
        }
    }

    private record PendingCommand(Runnable action, Consumer<Exception> onError, long deadline) {
    }
}
