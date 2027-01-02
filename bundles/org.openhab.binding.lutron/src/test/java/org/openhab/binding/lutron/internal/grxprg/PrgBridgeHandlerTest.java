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
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.lutron.internal.net.FakeTelnetServer;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;

/**
 * Tests for the connection handling of {@link PrgBridgeHandler} against a fake GRX-PRG on the loopback interface.
 *
 * @author Peter J Wojciechowski - Initial contribution
 */
@NonNullByDefault
@Timeout(value = 90, unit = TimeUnit.SECONDS)
public class PrgBridgeHandlerTest {
    private static final long WAIT_MS = TimeUnit.SECONDS.toMillis(FakeTelnetServer.WAIT_SECONDS);

    private final Bridge bridge = mock(Bridge.class);
    private final ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
    private @NonNullByDefault({}) FakeTelnetServer server;
    private @NonNullByDefault({}) PrgBridgeHandler handler;

    @BeforeEach
    public void setUp() throws IOException {
        server = new FakeTelnetServer();
        when(bridge.getUID()).thenReturn(new ThingUID("lutron:prgbridge:test"));
        when(bridge.getStatusInfo()).thenReturn(new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE, null));
        when(bridge.getThings()).thenReturn(List.of());
        createHandler(1);
    }

    /** The handler reads its configuration when it is created and again when the Thing is updated. */
    private void createHandler(int retryPolling) {
        configure("lutron", retryPolling);
        handler = new PrgBridgeHandler(bridge, server.port());
        handler.setCallback(callback);
    }

    @AfterEach
    public void tearDown() throws IOException {
        handler.dispose();
        server.close();
    }

    private void configure(String userName, int retryPolling) {
        when(bridge.getConfiguration()).thenReturn(new Configuration(
                Map.of("ipAddress", "127.0.0.1", "userName", userName, "retryPolling", retryPolling)));
    }

    private void login(FakeTelnetServer.Connection prg, String answer) throws IOException {
        login(prg, "lutron", answer);
    }

    private void login(FakeTelnetServer.Connection prg, String userName, String answer) throws IOException {
        prg.send("login: ");
        assertEquals(userName, prg.expectLine());
        prg.send(answer + "\r\n");
    }

    private void verifyStatus(ThingStatus status) {
        verify(callback, timeout(WAIT_MS).atLeastOnce()).statusUpdated(eq(bridge),
                argThat(info -> info.getStatus() == status));
    }

    @Test
    public void failedLoginIsRetried() throws Exception {
        handler.initialize();
        login(server.accept(), "login incorrect");
        verifyStatus(ThingStatus.OFFLINE);

        login(server.accept(), "connection established");

        verifyStatus(ThingStatus.ONLINE);
    }

    @Test
    public void lostConnectionIsRetried() throws Exception {
        handler.initialize();
        FakeTelnetServer.Connection first = server.accept();
        login(first, "connection established");
        verifyStatus(ThingStatus.ONLINE);

        first.close();

        login(server.accept(), "connection established");
        verify(callback, timeout(WAIT_MS).atLeast(2)).statusUpdated(eq(bridge),
                argThat(info -> info.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void connectionAttemptsDoNotOverlap() throws Exception {
        handler.initialize();
        handler.initialize(); // schedules another attempt at the same time
        FakeTelnetServer.Connection prg = server.accept();

        assertNull(server.pollAccept(2_000), "a second attempt started while the first was logging in");

        login(prg, "connection established");
        verifyStatus(ThingStatus.ONLINE);
        assertNull(server.pollAccept(2_000), "the postponed attempt replaced a working connection");
    }

    @Test
    public void configurationChangedDuringALoginIsUsedWithoutWaitingForARetry() throws Exception {
        createHandler(3_600);
        handler.initialize();
        server.accept(); // its login waits for a prompt that never comes

        configure("changed", 3_600);
        handler.thingUpdated(bridge);

        login(server.accept(), "changed", "connection established");
        verifyStatus(ThingStatus.ONLINE);
    }

    @Test
    public void loginWithTheOldConfigurationEndsWhenTheBridgeIsInitializedAgain() throws Exception {
        AtomicBoolean disposeTooEarly = new AtomicBoolean();
        handler = new PrgBridgeHandler(bridge, server.port()) {
            @Override
            public void dispose() {
                // Has no effect if it comes just before the connection is established
                if (!disposeTooEarly.getAndSet(false)) {
                    super.dispose();
                }
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        FakeTelnetServer.Connection first = server.accept();
        first.send("login: ");
        assertEquals("lutron", first.expectLine());
        assertEquals("", first.expectLine());

        configure("changed", 1);
        disposeTooEarly.set(true);
        // A connection that is ONLINE is not replaced
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        handler.thingUpdated(bridge);
        try {
            first.send("connection established\r\n");
        } catch (IOException e) {
            // the binding has already closed the connection
        }

        login(server.accept(), "changed", "connection established");
        verifyStatus(ThingStatus.ONLINE);
    }

    @Test
    public void retryLeftFromBeforeALoginDoesNotReplaceTheConnection() throws Exception {
        createHandler(3);
        handler.initialize();
        // Fails because the first attempt has not started yet, and schedules a retry for after it
        handler.handleCommand(new ChannelUID("lutron:prgbridge:test:schedule"), new DecimalType(1));
        login(server.accept(), "connection established");
        verifyStatus(ThingStatus.ONLINE);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);

        assertNull(server.pollAccept(5_000), "the retry replaced a working connection");
    }

    @Test
    public void resetRightAfterTheLoginIsRetriedEvenWithoutADelay() throws Exception {
        createHandler(0);
        handler.initialize();
        // The retry can be due before the attempt that processes the reset has ended
        login(server.accept(), "connection established\r\n~:Reseting Device... 1 OK");

        login(server.accept(), "connection established");

        verifyStatus(ThingStatus.ONLINE);
    }
}
