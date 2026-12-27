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
import static org.openhab.binding.mercedesme.internal.Constants.*;
import static org.openhab.binding.mercedesme.internal.handler.VehicleFixture.ALL_COMMANDS;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.mercedesme.internal.utils.ChannelStateMap;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.types.RefreshType;
import org.slf4j.LoggerFactory;

import com.daimler.mbcarkit.proto.Acp.ACP.CommandType;
import com.daimler.mbcarkit.proto.Acp.VehicleAPI.CommandState;
import com.daimler.mbcarkit.proto.VehicleCommands.CommandRequest;
import com.daimler.mbcarkit.proto.VehicleCommands.ZEVPreconditioningConfigureSeats;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatus;
import com.daimler.mbcarkit.proto.Vehicleapi.AppTwinCommandStatusUpdatesByPID;
import com.daimler.mbcarkit.proto.Vehicleapi.VehicleAPIError;
import com.google.protobuf.Value;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * {@link VehicleHandlerCommandTest} checks how the {@link VehicleHandler} wires commands to the
 * {@link CommandTracker}: the result channels, the lifecycle of the handler and the races with the channel updates.
 * The state machine itself is tested in {@link CommandTrackerTest}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class VehicleHandlerCommandTest {
    private static final String ERROR = GROUP_COMMAND + "#" + OH_CHANNEL_CMD_ERROR;
    private static final String RESULT = GROUP_COMMAND + "#" + OH_CHANNEL_CMD_RESULT;
    private static final String ID = GROUP_COMMAND + "#" + OH_CHANNEL_CMD_ID;
    private static final long PROCESS = 100;
    private static final String LOGGER_NAME = "org.openhab.binding.mercedesme.internal.handler";

    private final VehicleFixture f = new VehicleFixture(ALL_COMMANDS);
    private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

    @AfterEach
    void detachLogAppender() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.getLogger(LOGGER_NAME).detachAppender(logAppender);
        context.getLogger(LOGGER_NAME).setLevel(null);
        logAppender.stop();
    }

    private void captureLogs(Level level) {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        logAppender.setContext(context);
        logAppender.start();
        context.getLogger(LOGGER_NAME).addAppender(logAppender);
        context.getLogger(LOGGER_NAME).setLevel(level);
    }

    private List<String> logMessages() {
        return logAppender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Sends one command through a writable channel and returns the request id of the sent message. */
    private String send() {
        int before = f.sent().size();
        f.handler.handleCommand(f.channel(GROUP_HVAC, "active"), OnOffType.ON);
        assertEquals(before + 1, f.sent().size(), "Number of requests sent");
        return f.request(before).getRequestId();
    }

    private static VehicleAPIError error(String code, String message) {
        return VehicleAPIError.newBuilder().setCode(code).setMessage(message).build();
    }

    private void deliver(AppTwinCommandStatus.Builder status, long process) {
        f.handler.distributeCommandStatus(AppTwinCommandStatusUpdatesByPID.newBuilder()
                .putUpdatesByPid(process,
                        status.setType(CommandType.TEMPERATURECONFIGURE).setTimestampInMs(1_700_000_000_000L).build())
                .build());
    }

    private void deliver(long process, String requestId, CommandState state, VehicleAPIError... errors) {
        deliver(AppTwinCommandStatus.newBuilder().setRequestId(requestId).setState(state).addAllErrors(List.of(errors)),
                process);
    }

    /** First status of a process: carries the request id. */
    private void link(String requestId) {
        deliver(PROCESS, requestId, CommandState.ACKED_BY_APPTWIN);
    }

    private List<String> commandUpdates() {
        return f.listener.updates(ERROR, RESULT, ID);
    }

    private String commandState(String channel) {
        return f.state(GROUP_COMMAND, channel).toString();
    }

    private Thread startThread(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void awaitBlocked(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.BLOCKED) {
            assertTrue(thread.isAlive() && System.nanoTime() < deadline, "thread is " + thread.getState());
            LockSupport.parkNanos(1_000_000L);
        }
    }

    private static void join(Thread thread) throws InterruptedException {
        thread.join(TimeUnit.SECONDS.toMillis(10));
        assertFalse(thread.isAlive(), "thread did not finish");
    }

    @Test
    void whenCommandIsSentThenPendingAndTheRequestIdAreUpdated() {
        String requestId = send();

        assertEquals("pending", commandState(OH_CHANNEL_CMD_RESULT));
        assertEquals(requestId, commandState(OH_CHANNEL_CMD_ID));
    }

    @ParameterizedTest
    @CsvSource({ "FINISHED, false, ok, UNDEF", "FAILED, false, failed, UNDEF",
            "FAILED, true, failed, 'E-1: first message'" })
    void whenStatusEndsTheCommandThenResultAndErrorAreUpdated(CommandState state, boolean withError, String result,
            String error) {
        link(send());

        deliver(PROCESS, "", state,
                withError ? new VehicleAPIError[] { error("E-1", "first message") } : new VehicleAPIError[0]);

        assertEquals(result, commandState(OH_CHANNEL_CMD_RESULT));
        assertEquals(error, commandState(OH_CHANNEL_CMD_ERROR));
    }

    @Test
    void whenMessageCannotBeWrittenThenResultIsNoConnection() {
        send();

        f.account.getWriteListeners().get(0).onNotWritten();

        assertEquals("no-connection", commandState(OH_CHANNEL_CMD_RESULT));
    }

    @Test
    void whenHandlerIsDisposedThenAQueuedCommandIsNotWrittenAndIsDiscarded() {
        send();

        f.handler.dispose();

        assertFalse(f.account.getWriteListeners().get(0).beforeWrite());
        assertTrue(f.account.getWriteListeners().get(0).isDiscarded());
    }

    @Test
    void whenActionOrChannelCommandArrivesAfterDisposeThenNothingIsSentOrPublished() {
        f.handler.dispose();

        assertFalse(f.handler.setSeats(true, null, null, null));
        f.handler.handleCommand(f.channel(GROUP_HVAC, "active"), OnOffType.ON);

        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void whenAccountWasCapturedBeforeDisposeThenTheSubmissionSendsNothing(boolean initializedAgain) {
        VehicleHandler.CommandTarget target = f.handler.commandTarget();
        assertNotNull(target);
        f.handler.dispose();
        if (initializedAgain) {
            f.initialize();
        }
        CommandRequest request = CommandRequest.newBuilder().setRequestId("req-captured")
                .setZevPreconditionConfigureSeats(ZEVPreconditioningConfigureSeats.getDefaultInstance()).build();

        assertFalse(f.handler.submitCommand(target, request));

        assertEquals(List.of(), f.sent());
        assertEquals(List.of(), commandUpdates());
    }

    @Test
    void whenHandlerIsInitializedAgainAfterDisposeThenCommandsAreSentAndTrackedAgain() {
        send();
        f.handler.dispose();
        f.initialize();

        String requestId = send();
        f.scheduler.advance(Duration.ofSeconds(120));

        assertEquals(requestId, commandState(OH_CHANNEL_CMD_ID));
        assertEquals("no-connection", commandState(OH_CHANNEL_CMD_RESULT));
    }

    @Test
    @Timeout(60)
    void whenARefreshRacesWithTheResultThenTheResultIsNotOverwrittenByPending() throws InterruptedException {
        link(send());
        f.listener.clearUpdates();
        Thread refresher;
        // the test thread holds the handler monitor, so the refresh waits while the result is published
        synchronized (f.handler) {
            refresher = startThread(() -> f.handler.handleCommand(f.channel(GROUP_COMMAND, OH_CHANNEL_CMD_RESULT),
                    RefreshType.REFRESH));
            awaitBlocked(refresher);
            deliver(PROCESS, "", CommandState.FINISHED);
        }
        join(refresher);

        List<String> results = f.listener.updates(RESULT);
        assertEquals(RESULT + "=ok", results.get(results.size() - 1), "last published result");
        ChannelStateMap stored = f.handler.eventStorage.get(RESULT);
        assertNotNull(stored);
        assertEquals("ok", stored.getState().toString(), "stored result");
    }

    @Test
    @Timeout(60)
    void whenARefreshRacesWithDisposeThenNothingIsPublishedOrStoredAfterwards() throws InterruptedException {
        link(send());
        Thread refresher;
        synchronized (f.handler) {
            refresher = startThread(() -> f.handler.handleCommand(f.channel(GROUP_COMMAND, OH_CHANNEL_CMD_RESULT),
                    RefreshType.REFRESH));
            awaitBlocked(refresher);
            f.handler.dispose();
            f.listener.clearUpdates();
        }
        join(refresher);

        assertEquals(List.of(), commandUpdates());
        assertFalse(f.handler.eventStorage.containsKey(RESULT), "stored state of cmd-result stays removed");
    }

    @Test
    @Timeout(60)
    void whenDisposeRunsWhileAResultIsDeliveredThenItWaitsAndNothingIsPublishedAfterwards()
            throws InterruptedException {
        link(send());
        f.listener.clearUpdates();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.listener.hook = (channel, state) -> {
            if (RESULT.equals(channel)) {
                entered.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        Thread ender = startThread(() -> deliver(PROCESS, "", CommandState.FINISHED));
        assertTrue(entered.await(10, TimeUnit.SECONDS), "delivery of the result started");
        Thread disposer = startThread(f.handler::dispose);
        try {
            // dispose() takes the handler monitor that the delivery holds
            awaitBlocked(disposer);
        } finally {
            release.countDown();
        }
        join(disposer);
        List<String> afterDispose = commandUpdates();
        join(ender);

        assertEquals(afterDispose, commandUpdates(), "nothing is published after dispose returned");
        assertFalse(f.handler.eventStorage.containsKey(RESULT), "stored state of cmd-result is removed");
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void whenStatusHasAttributesAndForeignRequestIdThenNoLogEntryContainsThem(boolean unknownState) {
        send();
        captureLogs(Level.TRACE);
        VehicleAPIError withAttributes = VehicleAPIError.newBuilder().setCode("E-1").setMessage("first message")
                .putAttributes("detail", Value.newBuilder().setStringValue("secret-value").build()).build();
        AppTwinCommandStatus.Builder status = AppTwinCommandStatus.newBuilder().setRequestId("req-foreign")
                .addErrors(withAttributes);
        if (unknownState) {
            // an enum value unknown to the proto makes getState() fail, the status cannot be decoded
            status.setStateValue(999);
        } else {
            status.setState(CommandState.FAILED);
        }

        deliver(status, 200);

        assertEquals(unknownState,
                logMessages().stream().anyMatch(message -> message.toLowerCase(Locale.ROOT).contains("cannot decode")));
        for (String message : logMessages()) {
            assertFalse(
                    message.contains("secret-value") || message.contains("detail") || message.contains("req-foreign"),
                    message);
        }
    }
}
