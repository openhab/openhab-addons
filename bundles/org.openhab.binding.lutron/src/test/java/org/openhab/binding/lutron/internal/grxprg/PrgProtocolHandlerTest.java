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
package org.openhab.binding.lutron.internal.grxprg;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.openhab.binding.lutron.internal.net.FakeTelnetServer;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.State;

/**
 * Tests for {@link PrgProtocolHandler} against a fake GRAFIK Eye PRG interface on the loopback interface.
 *
 * @author Peter J Wojciechowski - Initial contribution
 */
@NonNullByDefault
@Timeout(value = 60, unit = TimeUnit.SECONDS)
public class PrgProtocolHandlerTest {
    private static final long WAIT_MS = TimeUnit.SECONDS.toMillis(FakeTelnetServer.WAIT_SECONDS);

    private final PrgHandlerCallback callback = mock(PrgHandlerCallback.class);
    private @NonNullByDefault({}) FakeTelnetServer server;
    private @NonNullByDefault({}) SocketSession session;
    private @NonNullByDefault({}) PrgProtocolHandler handler;
    private @NonNullByDefault({}) FakeTelnetServer.Connection prg;

    @BeforeEach
    public void setUp() throws Exception {
        server = new FakeTelnetServer();
        session = new SocketSession("test", "127.0.0.1", server.port());
        handler = new PrgProtocolHandler(session, callback);
        session.connect();
        prg = server.accept();
    }

    @AfterEach
    public void tearDown() throws IOException {
        session.disconnect();
        server.close();
    }

    /**
     * Runs the blocking login on a helper thread and returns its outcome: null on success, the failure message, or
     * the exception thrown.
     */
    private BlockingQueue<Object> loginInBackground() {
        BlockingQueue<Object> outcome = new LinkedBlockingQueue<>();
        Thread login = new Thread(() -> {
            try {
                String result = handler.login("lutron");
                outcome.add(result == null ? "OK" : result);
            } catch (Exception e) {
                outcome.add(e);
            }
        }, "test-login");
        login.setDaemon(true);
        login.start();
        return outcome;
    }

    private @Nullable Object outcome(BlockingQueue<Object> outcome) throws InterruptedException {
        return outcome.poll(WAIT_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Returns the next command the handler sent, skipping the blank line the protocol puts after each command.
     */
    private String nextCommand() throws IOException {
        String line;
        do {
            line = prg.expectLine();
        } while (line.isEmpty());
        return line;
    }

    private void loggedIn() throws Exception {
        BlockingQueue<Object> outcome = loginInBackground();
        prg.send("login: ");
        assertEquals("lutron", nextCommand());
        prg.send("connection established\r\n");
        assertEquals("OK", outcome(outcome));
        clearInvocations(callback);
    }

    private void respond(String response) throws IOException {
        prg.send(response + "\r\n");
    }

    /**
     * Sends a schedule report and waits for it. Responses are dispatched in order, so every response sent before it
     * has been handled once it arrives.
     */
    private void awaitSchedule(int schedule) throws Exception {
        respond("~:rs " + schedule + " 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(schedule));
    }

    @Test
    public void loginGoesOnline() throws Exception {
        BlockingQueue<Object> outcome = loginInBackground();
        prg.send("login: ");
        assertEquals("lutron", nextCommand());
        prg.send("\r\nconnection established\r\n");

        assertEquals("OK", outcome(outcome));
        verify(callback).statusChanged(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
    }

    @Test
    public void silentInterfaceFailsTheLoginWithinItsTimeout() throws Exception {
        long start = System.nanoTime();
        BlockingQueue<Object> outcome = loginInBackground();

        Object result = outcome(outcome);

        assertInstanceOf(Exception.class, result);
        assertTrue(System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(WAIT_MS));
        verify(callback, never()).statusChanged(eq(ThingStatus.ONLINE), any(), any());
    }

    @Test
    public void unexpectedGreetingIsAProtocolViolation() throws Exception {
        BlockingQueue<Object> outcome = loginInBackground();
        prg.send("Welcome to something else\r\n");

        String result = assertInstanceOf(String.class, outcome(outcome));
        assertTrue(result.startsWith("Protocol violation"), result);
    }

    @Test
    public void rejectedLoginFails() throws Exception {
        BlockingQueue<Object> outcome = loginInBackground();
        prg.send("login: ");
        nextCommand();
        prg.send("~ERROR # 101 OK\r\n");

        assertEquals("login failed", outcome(outcome));
        verify(callback, never()).statusChanged(eq(ThingStatus.ONLINE), any(), any());
    }

    @Test
    public void firstResponseAfterLoginIsProcessed() throws Exception {
        BlockingQueue<Object> outcome = loginInBackground();
        prg.send("login: ");
        assertEquals("lutron", nextCommand());
        // The interface may answer straight away, before the binding is done switching to normal processing
        prg.send("connection established\r\n~:rs 2 1 OK\r\n");
        assertEquals("OK", outcome(outcome));

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(2));
    }

    /** A session that is not connected, so that a test decides exactly when each response arrives. */
    private static class ManualSession extends SocketSession {
        private final List<Object> greeting;
        private @Nullable SocketSessionCallback loginCallback;

        ManualSession() {
            this("login", "connection established");
        }

        /**
         * @param greeting the responses and exceptions that arrive as soon as the login starts
         */
        ManualSession(Object... greeting) {
            super("test", "127.0.0.1", 1);
            this.greeting = List.of(greeting);
        }

        @Override
        @NonNullByDefault({})
        public void setCallback(SocketSessionCallback callback) {
            super.setCallback(callback);
            if (loginCallback == null) {
                loginCallback = callback;
                for (Object item : greeting) {
                    if (item instanceof Exception exception) {
                        callback.responseException(exception);
                    } else {
                        callback.responseReceived(item.toString());
                    }
                }
            }
        }

        @Override
        @NonNullByDefault({})
        public void sendCommand(String command) {
        }

        SocketSessionCallback loginCallback() {
            SocketSessionCallback current = loginCallback;
            assertNotNull(current);
            return current;
        }

        /** Disconnects as far as the callback is concerned */
        void dropCallback() {
            replaceCallback(loginCallback(), null);
        }
    }

    private void loginWith(ManualSession manualSession) throws Exception {
        assertNull(new PrgProtocolHandler(manualSession, callback).login("lutron"));
    }

    /** Delivers responses to the login callback while the handler reports that it is online. */
    private void whenGoingOnline(ManualSession manualSession, Consumer<SocketSessionCallback> action) {
        doAnswer(invocation -> {
            action.accept(manualSession.loginCallback());
            return null;
        }).when(callback).statusChanged(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
    }

    @Test
    public void responseTheSessionStillHandsToTheLoginCallbackIsProcessed() throws Exception {
        // The session can pick the callback just before the login replaces it and deliver just after
        ManualSession manualSession = new ManualSession();
        loginWith(manualSession);

        manualSession.loginCallback().responseReceived("~:rs 2 1 OK");

        verify(callback).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(2));
    }

    @Test
    public void connectionLostRightAfterLoginIsReportedThroughTheLoginCallback() throws Exception {
        ManualSession manualSession = new ManualSession();
        loginWith(manualSession);

        manualSession.loginCallback().responseException(new IOException("server closed connection"));

        verify(callback).statusChanged(eq(ThingStatus.OFFLINE), eq(ThingStatusDetail.COMMUNICATION_ERROR), any());
    }

    @Test
    public void responsesDuringTheSwitchAreProcessedInOrder() throws Exception {
        ManualSession manualSession = new ManualSession();
        whenGoingOnline(manualSession, current -> {
            for (int schedule = 0; schedule < 3; schedule++) {
                current.responseReceived("~:rs " + schedule + " 1 OK");
            }
        });

        loginWith(manualSession);

        InOrder order = inOrder(callback);
        for (int schedule = 0; schedule < 3; schedule++) {
            order.verify(callback).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(schedule));
        }
    }

    @Test
    public void responseThatCannotBeProcessedDoesNotFailTheLogin() throws Exception {
        // The bridge handler throws for a control unit that has no Thing
        doThrow(new IllegalArgumentException("no such control unit")).when(callback)
                .stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(1));
        ManualSession manualSession = new ManualSession();
        whenGoingOnline(manualSession, current -> {
            current.responseReceived("~:rs 1 1 OK");
            current.responseReceived("~:rs 2 1 OK");
        });

        loginWith(manualSession);

        verify(callback).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(2));
    }

    @Test
    public void connectionLostBeforeTheSwitchFailsTheLogin() throws Exception {
        ManualSession manualSession = new ManualSession();
        whenGoingOnline(manualSession, current -> current.responseException(new IOException("server closed")));

        assertThrows(IOException.class, () -> loginWith(manualSession));
    }

    @Test
    public void disconnectDuringTheSwitchEndsIt() throws Exception {
        ManualSession manualSession = new ManualSession();
        doAnswer(invocation -> {
            manualSession.dropCallback(); // as PrgBridgeHandler does when it disconnects
            return null;
        }).when(callback).statusChanged(eq(ThingStatus.OFFLINE), eq(ThingStatusDetail.DUTY_CYCLE), any());
        whenGoingOnline(manualSession, current -> {
            current.responseReceived("~:Reseting Device... 1 OK");
            current.responseReceived("~:rs 2 1 OK");
            current.responseException(new IOException("server closed connection"));
        });

        // Not an IOException, which would replace the reason for being offline
        loginWith(manualSession);

        verify(callback).statusChanged(eq(ThingStatus.OFFLINE), eq(ThingStatusDetail.DUTY_CYCLE), any());
        verify(callback, never()).stateChanged(any(), any());
        assertTrue(manualSession.isCurrentCallback(null), "the disconnected session was given a callback");
    }

    @Test
    public void connectionAlreadyLostWhenTheLoginCompletesIsNeverOnline() {
        ManualSession manualSession = new ManualSession("login", "connection established",
                new IOException("server closed connection"));

        assertThrows(IOException.class, () -> loginWith(manualSession));

        verify(callback, never()).statusChanged(any(), any(), any());
    }

    /**
     * A session that holds up its dispatcher when it is about to deliver the end of the connection.
     */
    private class UndeliveredEndSession extends SocketSession {
        private final CountDownLatch paused = new CountDownLatch(1);
        private final CountDownLatch resume = new CountDownLatch(1);
        private volatile FakeTelnetServer.@Nullable Connection peer;
        private volatile boolean ending;

        UndeliveredEndSession() {
            super("test-undelivered", "127.0.0.1", server.port());
        }

        // First called once the login was accepted
        @Override
        boolean isCurrentCallback(@Nullable SocketSessionCallback callback) {
            FakeTelnetServer.Connection current = peer;
            if (!ending && current != null) {
                ending = true;
                try {
                    current.close();
                    assertTrue(paused.await(WAIT_MS, TimeUnit.MILLISECONDS), "the closed connection was not noticed");
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            return super.isCurrentCallback(callback);
        }

        @Override
        @NonNullByDefault({})
        SocketSessionCallback callbackForResponse() {
            SocketSessionCallback current = super.callbackForResponse();
            if (ending) {
                paused.countDown();
                try {
                    resume.await(WAIT_MS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return current;
        }
    }

    @Test
    public void connectionLostButNotYetDeliveredWhenTheLoginCompletesIsNeverOnline() throws Exception {
        UndeliveredEndSession ending = new UndeliveredEndSession();
        try {
            ending.connect();
            prg = server.accept();
            ending.peer = prg;
            handler = new PrgProtocolHandler(ending, callback);
            BlockingQueue<Object> outcome = loginInBackground();
            prg.send("login: ");
            assertEquals("lutron", nextCommand());
            prg.send("connection established\r\n");

            assertInstanceOf(IOException.class, outcome(outcome));
            verify(callback, never()).statusChanged(any(), any(), any());
        } finally {
            ending.resume.countDown();
            ending.disconnect();
        }
    }

    @Test
    public void disconnectRightBeforeGoingOnlineIsNeverOnline() throws Exception {
        ManualSession manualSession = new ManualSession("login", "connection established") {
            @Override
            void checkConnection() {
                dropCallback(); // as PrgBridgeHandler does when it disconnects
            }
        };

        loginWith(manualSession);

        verify(callback, never()).statusChanged(any(), any(), any());
    }

    @Test
    public void resetAlreadyReportedWhenTheLoginCompletesIsNeverOnline() throws Exception {
        ManualSession manualSession = new ManualSession("login", "connection established", "~:Reseting Device... 1 OK",
                new IOException("server closed connection"));
        doAnswer(invocation -> {
            manualSession.dropCallback(); // as PrgBridgeHandler does when it disconnects
            return null;
        }).when(callback).statusChanged(eq(ThingStatus.OFFLINE), any(), any());

        // Not an IOException, which would replace the reason for being offline
        loginWith(manualSession);

        verify(callback).statusChanged(eq(ThingStatus.OFFLINE), eq(ThingStatusDetail.DUTY_CYCLE), any());
        verify(callback, never()).statusChanged(eq(ThingStatus.ONLINE), any(), any());
    }

    @Test
    public void endlessResponsesDuringTheLoginFailIt() {
        ManualSession manualSession = new ManualSession();
        whenGoingOnline(manualSession, current -> {
            for (int i = 0; i <= PrgProtocolHandler.MAX_LOGIN_RESPONSES; i++) {
                current.responseReceived("~:rs 1 1 OK");
            }
        });

        IOException e = assertThrows(IOException.class, () -> loginWith(manualSession));
        assertTrue(String.valueOf(e.getMessage()).contains("Too many responses"), e.toString());
    }

    @Test
    public void responsesAfterAFailedLoginAreNotKept() throws Exception {
        // The session may already have picked the login callback for them
        ManualSession manualSession = new ManualSession("login", "~ERROR # 101 OK", "~:rs 1 1 OK");
        assertEquals("login failed", new PrgProtocolHandler(manualSession, callback).login("lutron"));

        manualSession.loginCallback().responseReceived("~:rs 2 1 OK");
        manualSession.loginCallback().responseException(new IOException("server closed connection"));

        assertEquals(0, assertInstanceOf(PrgProtocolHandler.NoDispatchingCallback.class, manualSession.loginCallback())
                .cachedResponses());
        assertTrue(manualSession.isCurrentCallback(null), "the login callback was left for the next connection");
        verifyNoInteractions(callback);
    }

    @Test
    public void responseRightAfterLoginIsProcessed() throws Exception {
        loggedIn();

        respond("~:rs 1 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(1));
    }

    @Test
    public void sceneStatusReportsEachPresentControlUnit() throws Exception {
        loggedIn();

        respond(":ss 1M3AMMMM");

        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_SCENE, new DecimalType(1));
        verify(callback, timeout(WAIT_MS)).stateChanged(3, PrgConstants.CHANNEL_SCENE, new DecimalType(3));
        verify(callback, timeout(WAIT_MS)).stateChanged(4, PrgConstants.CHANNEL_SCENE, new DecimalType(10));
        assertEquals(List.of("rzi 1", "rzi 3", "rzi 4"), List.of(nextCommand(), nextCommand(), nextCommand()));
        verify(callback, times(3)).stateChanged(anyInt(), eq(PrgConstants.CHANNEL_SCENE), any());
    }

    @Test
    public void unknownSceneCharacterIsSkipped() throws Exception {
        loggedIn();

        respond("~:ss Z2MMMMMM 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(2, PrgConstants.CHANNEL_SCENE, new DecimalType(2));
        verify(callback, never()).stateChanged(eq(1), eq(PrgConstants.CHANNEL_SCENE), any());
    }

    @Test
    public void zoneIntensityReportsZonesOneToSeven() throws Exception {
        loggedIn();

        // Zone 4 and zone 8 report their own index minus one, which the protocol uses for "zone not present"
        respond("~:zi 1 40 27 B 3 2 9 0 7 1 OK");

        String channel = PrgConstants.CHANNEL_ZONEINTENSITY;
        verify(callback, timeout(WAIT_MS)).stateChanged(1, channel + 7, new PercentType(0));
        verify(callback).stateChanged(1, channel + 1, new PercentType(50));
        verify(callback).stateChanged(1, channel + 2, new PercentType(30));
        verify(callback).stateChanged(1, channel + 3, new PercentType(8));
        verify(callback).stateChanged(1, channel + 5, new PercentType(1));
        verify(callback).stateChanged(1, channel + 6, new PercentType(7));
        verify(callback, never()).stateChanged(eq(1), eq(channel + 4), any());
        verify(callback, never()).stateChanged(eq(1), eq(channel + 8), any());
    }

    @Test
    public void zoneEightIntensityIsReported() throws Exception {
        loggedIn();

        respond("~:zi 1 0 1 2 3 4 5 6 40 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(50));
    }

    @Test
    public void zoneEightCanBeSteppedUpAndDown() throws Exception {
        loggedIn();
        respond("~:zi 1 0 1 2 3 4 5 6 0 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(0));

        handler.setZoneIntensity(1, 8, 0, true);
        handler.setZoneIntensity(1, 8, 0, true);
        handler.setZoneIntensity(1, 8, 0, false);

        assertEquals("szi 1 0 * * * * * * * 2", nextCommand());
        assertEquals("szi 1 0 * * * * * * * 3", nextCommand());
        assertEquals("szi 1 0 * * * * * * * 2", nextCommand());
    }

    @Test
    public void controlUnitsStepFromTheirOwnZoneIntensity() throws Exception {
        loggedIn();

        // Unit 1 zone 8 reports 20% (1A), then unit 2 zone 8 reports 80% (67)
        respond("~:zi 1 0 1 2 3 4 5 6 1A 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(20));
        respond("~:zi 2 0 1 2 3 4 5 6 67 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(2, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(80));

        handler.setZoneIntensity(1, 8, 0, true);
        handler.setZoneIntensity(2, 8, 0, true);

        assertEquals("szi 1 0 * * * * * * * 1B", nextCommand());
        assertEquals("szi 2 0 * * * * * * * 68", nextCommand());
    }

    @Test
    public void steppingBelowZeroDoesNotDelayTheNextRaise() throws Exception {
        loggedIn();
        respond("~:zi 1 0 1 0 3 4 5 6 7 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 3, new PercentType(0));

        handler.setZoneIntensity(1, 3, 0, false);
        handler.setZoneIntensity(1, 3, 0, true);

        assertEquals("szi 1 0 * * 0 * * * * *", nextCommand());
        // 1% is sent as 2
        assertEquals("szi 1 0 * * 2 * * * * *", nextCommand());
    }

    @Test
    public void reportedTimeUsesTheCalendarDate() throws Exception {
        loggedIn();

        respond("~:rt 7 5 11 23 26 2 1 OK");

        ArgumentCaptor<State> captor = ArgumentCaptor.forClass(State.class);
        verify(callback, timeout(WAIT_MS)).stateChanged(eq(PrgConstants.CHANNEL_TIMECLOCK), captor.capture());
        ZonedDateTime time = ((DateTimeType) captor.getValue()).getInstant().atZone(ZoneId.systemDefault());
        assertEquals(ZonedDateTime.of(2026, 11, 23, 7, 5, 0, 0, ZoneId.systemDefault()), time);
    }

    @Test
    public void reportedTwoDigitYearsBeforeFiftyAreThisCentury() throws Exception {
        loggedIn();

        respond("~:rt 23 59 1 31 49 1 1 OK");
        respond("~:rt 0 0 12 1 99 1 1 OK");

        ArgumentCaptor<State> captor = ArgumentCaptor.forClass(State.class);
        verify(callback, timeout(WAIT_MS).times(2)).stateChanged(eq(PrgConstants.CHANNEL_TIMECLOCK), captor.capture());
        ZonedDateTime first = ((DateTimeType) captor.getAllValues().get(0)).getInstant().atZone(ZoneId.systemDefault());
        ZonedDateTime second = ((DateTimeType) captor.getAllValues().get(1)).getInstant()
                .atZone(ZoneId.systemDefault());
        assertEquals(ZonedDateTime.of(2049, 1, 31, 23, 59, 0, 0, ZoneId.systemDefault()), first);
        assertEquals(ZonedDateTime.of(1999, 12, 1, 0, 0, 0, 0, ZoneId.systemDefault()), second);
    }

    @Test
    public void controlUnitInformationSetsTheLocks() throws Exception {
        loggedIn();

        // The eighth field is a hex bit set: bit 1 scene sequence, bit 2 zone lock, bit 3 scene lock
        respond("~:mu 2 1 A B C D E 8 G");

        verify(callback, timeout(WAIT_MS)).stateChanged(2, PrgConstants.CHANNEL_ZONELOCK, OnOffType.OFF);
        verify(callback).stateChanged(2, PrgConstants.CHANNEL_SCENELOCK, OnOffType.ON);
        verify(callback).stateChanged(2, PrgConstants.CHANNEL_SCENESEQ, OnOffType.OFF);

        respond("~:mu 3 1 A B C D E 6 G");

        verify(callback, timeout(WAIT_MS)).stateChanged(3, PrgConstants.CHANNEL_ZONELOCK, OnOffType.ON);
        verify(callback).stateChanged(3, PrgConstants.CHANNEL_SCENELOCK, OnOffType.OFF);
        verify(callback).stateChanged(3, PrgConstants.CHANNEL_SCENESEQ, OnOffType.ON);
    }

    @Test
    public void controlUnitInformationWithTheReplyTrailerSetsTheLocks() throws Exception {
        loggedIn();

        // Every reply ends in "N OK" (guide p. 6)
        respond("~:mu 2 35 4 51 6 1 1 8 0 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(2, PrgConstants.CHANNEL_SCENELOCK, OnOffType.ON);
        verify(callback).stateChanged(2, PrgConstants.CHANNEL_ZONELOCK, OnOffType.OFF);
        verify(callback).stateChanged(2, PrgConstants.CHANNEL_SCENESEQ, OnOffType.OFF);
    }

    @Test
    public void controlUnitInformationForAnUnknownControlUnitIsIgnored() throws Exception {
        loggedIn();

        respond("~:mu 0 35 4 51 6 1 1 8 0 1 OK");
        respond("~:mu 9 35 4 51 6 1 1 8 0 1 OK");
        awaitSchedule(1);

        verify(callback, never()).stateChanged(anyInt(), anyString(), any());
    }

    @Test
    @SuppressWarnings("PMD.SetDefaultLocale") // The regression only shows under a default locale with another calendar
    public void reportedTimeIsGregorianInAnyLocale() throws Exception {
        loggedIn();
        Locale formatLocale = Locale.getDefault(Locale.Category.FORMAT);
        // Thai (Thailand) uses the Buddhist calendar by default, where 2026 is 1483 AD
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("th-TH"));
        ArgumentCaptor<State> captor = ArgumentCaptor.forClass(State.class);
        try {
            respond("~:rt 7 5 11 23 26 2 1 OK");
            verify(callback, timeout(WAIT_MS)).stateChanged(eq(PrgConstants.CHANNEL_TIMECLOCK), captor.capture());
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, formatLocale);
        }

        ZonedDateTime time = ((DateTimeType) captor.getValue()).getInstant().atZone(ZoneId.systemDefault());
        assertEquals(ZonedDateTime.of(2026, 11, 23, 7, 5, 0, 0, ZoneId.systemDefault()), time);
    }

    @Test
    public void outOfRangeTimeIsIgnored() throws Exception {
        loggedIn();

        // Hour 0-23, minute 0-59, month 1-12, day 1-31 and valid for the month, day of week 1-7 (guide p. 13)
        for (String time : List.of("24 0 1 1 26 5", "7 60 1 1 26 5", "7 5 0 1 26 5", "7 5 13 1 26 5", "7 5 1 0 26 5",
                "7 5 1 32 26 5", "7 5 2 30 26 2", "7 5 1 1 26 0", "7 5 1 1 26 8")) {
            respond("~:rt " + time + " 1 OK");
        }
        awaitSchedule(1);

        verify(callback, never()).stateChanged(eq(PrgConstants.CHANNEL_TIMECLOCK), any());
    }

    @Test
    public void outOfRangeSunriseSunsetIsIgnored() throws Exception {
        loggedIn();

        // Hours are 0 to 24 and minutes 0 to 59 (guide p. 14)
        respond("~:ra 25 0 19 45 1 OK");
        respond("~:ra 6 60 19 45 1 OK");
        respond("~:ra 6 30 19 60 1 OK");
        respond("~:ra 6 30 24 0 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(eq(PrgConstants.CHANNEL_SUNSET), any());
        verify(callback, times(1)).stateChanged(eq(PrgConstants.CHANNEL_SUNRISE), any());
    }

    @Test
    public void responsesWithMissingExtraOrNonNumericFieldsChangeNothing() throws Exception {
        loggedIn();

        List<String> missingFields = List.of("~", "~:zi", "~:zi 1", "~:zi 1 40 27 B 1 OK", "~:zi 1 40 27 B 3 2 9 0 7",
                "~:rt", "~:rt 7 5 11 23 1 OK", "~:ra 6 30 1 OK", "~:s? R 3 1 OK", "~:rs", "~:rs OK", "~:ss",
                "~:ss 1A 1 OK", "~:mu 1 35 4", "~ERROR #", "~:Reseting Device...");
        List<String> extraFields = List.of("~:zi 1 40 27 B 3 2 9 0 7 9 1 OK", "~:rt 7 5 11 23 26 2 3 1 OK",
                "~:ra 6 30 19 45 0 1 OK", "~:s? R 3 12 30 9 1 OK", "~:rs 1 2 1 OK", "~:ss 1AMMMMMMM 1 OK",
                "~:mu 2 35 4 51 6 1 1 8 0 9 1 OK");
        List<String> nonNumericFields = List.of("~:zi x 40 27 B 3 2 9 0 7 1 OK", "~:rt 7 aa 11 23 26 2 1 OK",
                "~:ra 6 xx 19 45 1 OK", "~:s? R x 12 30 1 OK", "~:rs x 1 OK", "~:mu x 35 4 51 6 1 1 8 0 1 OK");
        for (List<String> responses : List.of(missingFields, extraFields, nonNumericFields)) {
            for (String response : responses) {
                respond(response);
            }
        }
        awaitSchedule(2);

        verify(callback, times(1)).stateChanged(anyString(), any());
        verify(callback, never()).stateChanged(anyInt(), anyString(), any());
        verify(callback, never()).statusChanged(any(), any(), any());
    }

    @Test
    public void setTimeSendsTheTimeclockFormat() throws Exception {
        loggedIn();
        Calendar monday = new GregorianCalendar(2026, Calendar.NOVEMBER, 23, 7, 5, 30);

        handler.setTime(monday);

        assertEquals("ST 7 05 11 23 26 2", nextCommand());
    }

    @Test
    @SuppressWarnings("PMD.SetDefaultLocale") // The regression only shows under a default locale with non-ASCII digits
    public void setTimeSendsAsciiDigitsInAnyLocale() throws Exception {
        loggedIn();
        Calendar monday = new GregorianCalendar(2026, Calendar.NOVEMBER, 23, 7, 5, 30);
        Locale formatLocale = Locale.getDefault(Locale.Category.FORMAT);
        // Arabic (Egypt) formats numbers with Arabic-Indic digits by default
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"));
        try {
            handler.setTime(monday);
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, formatLocale);
        }

        assertEquals("ST 7 05 11 23 26 2", nextCommand());
    }

    @Test
    public void setTimeRejectsYearsTheTwoDigitYearCannotCarry() throws Exception {
        loggedIn();

        handler.setTime(new GregorianCalendar(1951, Calendar.JANUARY, 1, 0, 0));
        assertEquals("ST 0 00 01 1 51 2", nextCommand());
        handler.setTime(new GregorianCalendar(2049, Calendar.DECEMBER, 31, 23, 59));
        assertEquals("ST 23 59 12 31 49 6", nextCommand());

        // The controller reads 51 as 1951 and does not define 50
        for (int year : List.of(1950, 2050, 2051)) {
            Calendar time = new GregorianCalendar(year, Calendar.NOVEMBER, 23, 7, 5);
            assertThrows(IllegalArgumentException.class, () -> handler.setTime(time), Integer.toString(year));
        }
        handler.refreshTime();
        assertEquals("RT", nextCommand());
    }

    @Test
    public void shadeZoneIntensityUsesTheShadeTable() throws Exception {
        when(callback.isShade(2, 1)).thenReturn(true);
        loggedIn();

        respond("~:zi 2 71 1 2 3 4 5 6 7 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(2, PrgConstants.CHANNEL_ZONEINTENSITY + 1, new PercentType(3));
    }

    @Test
    public void unparsableZoneIntensitySkipsOnlyThatZone() throws Exception {
        loggedIn();

        respond("~:zi 1 ZZ 40 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 2, new PercentType(50));
        verify(callback, times(1)).stateChanged(anyInt(), startsWith(PrgConstants.CHANNEL_ZONEINTENSITY), any());
    }

    @Test
    public void zoneOneTurningOffIsReported() throws Exception {
        loggedIn();

        // Zone 1's placeholder for "not present" is 0, but every control unit has zones 1 and 2
        respond("~:zi 1 0 1 2 3 4 5 6 7 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 1, new PercentType(0));
        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 2, new PercentType(1));
    }

    @Test
    public void missingZonesAreNotReported() throws Exception {
        loggedIn();

        respond("~:zi 1 40 27 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback, times(2)).stateChanged(eq(1), startsWith(PrgConstants.CHANNEL_ZONEINTENSITY), any());
    }

    @Test
    public void aZoneThatReportedALevelReadsItsPlaceholderValueAsALevel() throws Exception {
        loggedIn();

        // 7h is both zone 8's "not present" placeholder and 5%
        respond("~:zi 1 0 1 2 3 4 5 6 40 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(50));
        respond("~:zi 1 0 1 2 3 4 5 6 7 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(5));

        handler.setZoneIntensity(1, 8, 0, true);
        // 6% is sent as 8
        assertEquals("szi 1 0 * * * * * * * 8", nextCommand());
    }

    @Test
    public void zonePresenceIsForgottenOnReconnect() throws Exception {
        loggedIn();
        respond("~:zi 1 0 1 2 3 4 5 6 40 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(50));

        // A unit without zone 8 answers at the same address after the reconnect
        session.disconnect();
        session.connect();
        prg = server.accept();
        loggedIn();
        respond("~:zi 1 0 1 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback, never()).stateChanged(eq(1), eq(PrgConstants.CHANNEL_ZONEINTENSITY + 8), any());
    }

    @Test
    public void aStepBeforeAnyReportedLevelRequestsTheLevelsInstead() throws Exception {
        loggedIn();

        handler.setZoneIntensity(1, 8, 0, true);
        assertEquals("rzi 1", nextCommand());

        respond("~:zi 1 0 1 2 3 4 5 6 40 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(50));
        handler.setZoneIntensity(1, 8, 0, true);
        // 51% is sent as 42
        assertEquals("szi 1 0 * * * * * * * 42", nextCommand());
    }

    @Test
    public void aStepAfterAReconnectDoesNotUseTheOldLevel() throws Exception {
        loggedIn();
        respond("~:zi 1 0 1 2 3 4 5 6 40 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 8, new PercentType(50));

        session.disconnect();
        session.connect();
        prg = server.accept();
        loggedIn();
        // 7 is zone 8's "not present" value as well as 5%, so it does not tell the level
        respond("~:zi 1 0 1 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        handler.setZoneIntensity(1, 8, 0, true);
        assertEquals("rzi 1", nextCommand());
    }

    @Test
    public void loweringFromFullBrightnessSendsALowerLevel() throws Exception {
        loggedIn();

        // 99% and 100% are both sent as 7Fh, so a step from 100% that sent 99% would leave the zone at full
        respond("~:zi 1 7F 1 2 3 4 5 6 7 1 OK");
        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 1,
                new PercentType(100));
        handler.setZoneIntensity(1, 1, 0, false);
        assertEquals("szi 1 0 7E * * * * * * *", nextCommand());

        // The unit reports its unchanged level before acting on the command
        respond("~:zi 1 7F 1 2 3 4 5 6 7 1 OK");
        verify(callback, timeout(WAIT_MS).times(2)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 1,
                new PercentType(100));
        handler.setZoneIntensity(1, 1, 0, false);
        assertEquals("szi 1 0 7E * * * * * * *", nextCommand());

        handler.setZoneIntensity(1, 1, 0, true);
        assertEquals("szi 1 0 7F * * * * * * *", nextCommand());
    }

    @Test
    public void rawIntensitiesBetweenTableEntriesAreDecoded() throws Exception {
        loggedIn();

        // 7Ch lies between 96% (7Bh) and 97% (7Dh), and 5h between 3% (4h) and 4% (6h)
        respond("~:zi 1 7C 1 5 3 4 5 6 7 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 3, new PercentType(4));
        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 1, new PercentType(97));
        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 2, new PercentType(1));

        handler.setZoneIntensity(1, 1, 0, true);
        assertEquals("szi 1 0 7E * * * * * * *", nextCommand());
    }

    @Test
    public void zoneIntensitiesOutsideTheProtocolRangeSkipOnlyThatZone() throws Exception {
        loggedIn();

        // 80h is above the 7Fh maximum, and D0h ("unaffected") is only valid in commands
        respond("~:zi 1 80 40 D0 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 2, new PercentType(50));
        verify(callback, times(1)).stateChanged(anyInt(), startsWith(PrgConstants.CHANNEL_ZONEINTENSITY), any());
    }

    @Test
    public void unknownShadeIntensitySkipsOnlyThatZone() throws Exception {
        when(callback.isShade(1, 1)).thenReturn(true);
        loggedIn();

        respond("~:zi 1 7F 40 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback).stateChanged(1, PrgConstants.CHANNEL_ZONEINTENSITY + 2, new PercentType(50));
        verify(callback, times(1)).stateChanged(anyInt(), startsWith(PrgConstants.CHANNEL_ZONEINTENSITY), any());
    }

    @Test
    public void zoneIntensitiesForAnUnknownControlUnitAreIgnored() throws Exception {
        loggedIn();

        respond("~:zi 0 40 40 2 3 4 5 6 7 1 OK");
        respond("~:zi 9 40 40 2 3 4 5 6 7 1 OK");
        awaitSchedule(1);

        verify(callback, never()).stateChanged(anyInt(), anyString(), any());
    }

    @Test
    public void sunriseAndSunset() throws Exception {
        loggedIn();

        respond("~:ra 6 30 19 45 1 OK");

        ArgumentCaptor<State> sunrise = ArgumentCaptor.forClass(State.class);
        ArgumentCaptor<State> sunset = ArgumentCaptor.forClass(State.class);
        verify(callback, timeout(WAIT_MS)).stateChanged(eq(PrgConstants.CHANNEL_SUNSET), sunset.capture());
        verify(callback).stateChanged(eq(PrgConstants.CHANNEL_SUNRISE), sunrise.capture());
        ZonedDateTime rise = ((DateTimeType) sunrise.getValue()).getInstant().atZone(ZoneId.systemDefault());
        ZonedDateTime set = ((DateTimeType) sunset.getValue()).getInstant().atZone(ZoneId.systemDefault());
        assertEquals(6, rise.getHour());
        assertEquals(30, rise.getMinute());
        assertEquals(19, set.getHour());
        assertEquals(45, set.getMinute());
    }

    @Test
    public void sunriseSunsetNotConfiguredIsIgnored() throws Exception {
        loggedIn();

        respond("~:ra 255 255 255 255 1 OK");
        respond("~:rs 2 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(2));
        verify(callback, never()).stateChanged(eq(PrgConstants.CHANNEL_SUNRISE), any());
    }

    @Test
    public void superSequenceStatus() throws Exception {
        loggedIn();

        respond("~:s? R 3 12 30 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SUPERSEQUENCENEXTSEC, new DecimalType(30));
        verify(callback).stateChanged(PrgConstants.CHANNEL_SUPERSEQUENCESTATUS, new StringType("R"));
        verify(callback).stateChanged(PrgConstants.CHANNEL_SUPERSEQUENCENEXTSTEP, new DecimalType(3));
        verify(callback).stateChanged(PrgConstants.CHANNEL_SUPERSEQUENCENEXTMIN, new DecimalType(12));
    }

    @Test
    public void buttonPressIsReportedVerbatim() throws Exception {
        loggedIn();

        respond("1 2 3 button");

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_BUTTONPRESS,
                new StringType("1 2 3 button"));
    }

    @Test
    public void resettingTakesTheBridgeOffline() throws Exception {
        loggedIn();

        respond("~:Reseting Device... 1 OK");

        verify(callback, timeout(WAIT_MS)).statusChanged(ThingStatus.OFFLINE, ThingStatusDetail.DUTY_CYCLE,
                "Device resetting");
    }

    @Test
    public void okErrorsAndUnknownResponsesChangeNothing() throws Exception {
        loggedIn();

        respond("~1 OK");
        respond("~ERROR # 6 1 OK");
        respond("~ERROR # 999 1 OK");
        respond("~:xx 1 2 3");
        respond(":zz");
        respond("   ");
        respond("~:rs 0 1 OK");

        verify(callback, timeout(WAIT_MS)).stateChanged(PrgConstants.CHANNEL_SCHEDULE, new DecimalType(0));
        verify(callback, never()).statusChanged(any(), any(), any());
        verify(callback, times(1)).stateChanged(eq(PrgConstants.CHANNEL_SCHEDULE), any());
        verify(callback, never()).stateChanged(eq(PrgConstants.CHANNEL_BUTTONPRESS), any());
        verify(callback, never()).stateChanged(anyInt(), anyString(), any());
    }

    @Test
    public void closedConnectionTakesTheBridgeOffline() throws Exception {
        loggedIn();

        prg.close();

        verify(callback, timeout(WAIT_MS)).statusChanged(eq(ThingStatus.OFFLINE),
                eq(ThingStatusDetail.COMMUNICATION_ERROR), contains("reading from PRG"));
    }

    @Test
    public void controlCommands() throws Exception {
        loggedIn();

        handler.selectScene(1, 5);
        handler.selectScene(2, 16);
        handler.setSceneLock(2, true);
        handler.setSceneSequence(3, false);
        handler.setZoneLock(4, true);
        handler.setZoneLower(1, 2);
        handler.setZoneLowerStop();
        handler.setZoneRaise(1, 2);
        handler.setZoneRaiseStop();
        handler.refreshZoneIntensity(2);
        handler.selectSchedule(1);
        handler.refreshTime();
        handler.refreshSchedule();
        handler.refreshSunriseSunset();
        handler.startSuperSequence();
        handler.pauseSuperSequence();
        handler.resumeSuperSequence();

        List<String> expected = List.of("A51", "AG2", "SL+2", "SQ-3", "ZL+4", "D12", "E", "B12", "C", "rzi 2", "SS 1",
                "RT", "RS", "RA", "QS", "Q?", "QP", "QC");
        for (String command : expected) {
            assertEquals(command, nextCommand());
        }
    }

    @Test
    public void refreshStateQueriesEverything() throws Exception {
        loggedIn();

        handler.refreshState(1);

        assertEquals(List.of("G", "RT", "RS", "RA", "Q?"),
                List.of(nextCommand(), nextCommand(), nextCommand(), nextCommand(), nextCommand()));
    }

    @Test
    public void zoneIntensityCommand() throws Exception {
        loggedIn();

        handler.setZoneIntensity(1, 3, 5, 50);
        handler.setZoneIntensity(2, 1, 75, 100);

        assertEquals("szi 1 5 * * 40 * * * * *", nextCommand());
        // Fades of a minute or more are sent in minutes, offset by 59
        assertEquals("szi 2 3C 7F * * * * * * *", nextCommand());
    }

    @Test
    public void fadesUpToAnHourAreSentInMinutes() throws Exception {
        loggedIn();

        // The fade time goes up to 60 minutes (guide p. 11), as the zonefade channel and fade setting allow
        handler.setZoneIntensity(1, 1, 121, 50);
        handler.setZoneIntensity(1, 1, 3600, 50);

        assertEquals("szi 1 3D 40 * * * * * * *", nextCommand());
        assertEquals("szi 1 77 40 * * * * * * *", nextCommand());
    }

    @Test
    public void shadeIntensityCommand() throws Exception {
        when(callback.isShade(1, 2)).thenReturn(true);
        loggedIn();

        handler.setZoneIntensity(1, 2, 0, 3);

        assertEquals("szi 1 0 * 3 * * * * * *", nextCommand());
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneIntensity(1, 2, 0, 6));
    }

    @Test
    public void commandArgumentsAreValidated() throws Exception {
        loggedIn();

        assertThrows(IllegalArgumentException.class, () -> handler.selectScene(0, 1));
        assertThrows(IllegalArgumentException.class, () -> handler.selectScene(9, 1));
        assertThrows(IllegalArgumentException.class, () -> handler.selectScene(1, -1));
        assertThrows(IllegalArgumentException.class, () -> handler.selectScene(1, 17));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneLower(1, 0));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneRaise(1, 9));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneIntensity(1, 1, -1, 50));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneIntensity(1, 1, 3601, 50));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneIntensity(1, 1, 0, -1));
        assertThrows(IllegalArgumentException.class, () -> handler.setZoneIntensity(1, 1, 0, 101));
        assertThrows(IllegalArgumentException.class, () -> handler.selectSchedule(3));
        assertThrows(IllegalArgumentException.class, () -> handler.refreshZoneIntensity(0));

        handler.refreshTime();
        assertEquals("RT", nextCommand(), "an invalid command must not send anything");
    }

    @Test
    public void sendingWhileDisconnectedTakesTheBridgeOffline() throws Exception {
        loggedIn();
        session.disconnect();

        handler.refreshTime();

        verify(callback).statusChanged(eq(ThingStatus.OFFLINE), eq(ThingStatusDetail.COMMUNICATION_ERROR),
                contains("disconnected"));
    }

    @Test
    public void loginTimeoutIsBounded() {
        // A missing login prompt must not block the caller beyond the five second response timeout
        assertTimeoutPreemptively(Duration.ofMillis(WAIT_MS),
                () -> assertThrows(Exception.class, () -> handler.login("lutron")));
    }
}
