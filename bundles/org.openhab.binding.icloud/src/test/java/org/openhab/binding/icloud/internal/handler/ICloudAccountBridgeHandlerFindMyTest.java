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
package org.openhab.binding.icloud.internal.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.ICloudApiAuthenticationException;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;

/**
 * Tests how {@link ICloudAccountBridgeHandler} reacts when Find My refuses the session with HTTP 450 or 421.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ICloudAccountBridgeHandlerFindMyTest extends HandlerTestSupport {

    private static final String FIND_MY = "https://p12-fmipweb.icloud.com:443/fmipservice/client/web/refreshClient";
    private static final ThingStatusInfo REFUSED = new ThingStatusInfo(ThingStatus.OFFLINE,
            ThingStatusDetail.COMMUNICATION_ERROR, "iCloud request failed with HTTP status 450");

    private static ICloudApiAuthenticationException refused(int status) {
        return new ICloudApiAuthenticationException(FIND_MY, status, "");
    }

    @Test
    void whenFindMyRefusesASessionRestoredWithValidateThenTheBindingSignsInAgainWithoutValidate() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(450)).thenReturn(DEVICE_DATA);

        initAndWait();

        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(ONLINE));
        verify(service).signInAgain();
        verify(service, times(1)).authenticate();
        verify(devices, times(2)).refreshClient();
    }

    @Test
    void whenFindMyRefusesARunningSessionThenTheBindingSignsInAgainAndRepeatsTheRequest() throws Exception {
        createHandler("secret", null);
        doThrow(refused(450)).doNothing().when(devices).playSound("device");
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(ONLINE));

        handler.findMyDevice("device");

        verify(service).signInAgain();
        verify(service, times(1)).authenticate();
        verify(devices, times(2)).playSound("device");
    }

    @Test
    void whenTheRefusalRemainsAfterTheSignInThenNoSecondSignIn() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(450));
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(REFUSED));

        handler.refreshData();

        verify(service, times(1)).signInAgain();
        verify(devices, times(3)).refreshClient();
        assertEquals(REFUSED, lastStatus());
    }

    @Test
    void whenTheRefusalRemainsAfterTheSignInThenALaterRefreshSignsInAgainAfterOneHour() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(450), refused(450), refused(450), refused(450))
                .thenReturn(DEVICE_DATA);
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(REFUSED));

        handler.clock = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(59));
        handler.refreshData();
        verify(service, times(1)).signInAgain();
        assertEquals(REFUSED, lastStatus());

        handler.clock = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(60));
        handler.refreshData();

        verify(service, times(2)).signInAgain();
        verify(devices, times(5)).refreshClient();
        assertEquals(ONLINE, lastStatus());
    }

    @Test
    void whenAFindMyRequestSucceededThenTheNextRefusalGetsOneNewSignIn() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(450)).thenReturn(DEVICE_DATA);
        doThrow(refused(450)).doNothing().when(devices).playSound("device");
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(ONLINE));

        handler.findMyDevice("device");

        verify(service, times(2)).signInAgain();
        verify(devices, times(2)).playSound("device");
    }

    @Test
    void whenTheThingIsInitializedAgainThenTheNextRefusalGetsOneNewSignIn() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(450));
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(REFUSED));

        handler.dispose();
        initAndWait();

        verify(service, timeout(10_000).times(2)).signInAgain();
    }

    @Test
    void whenFindMyAnswers421ThenTheSessionIsValidatedAndNotSignedInAgain() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenThrow(refused(421)).thenReturn(DEVICE_DATA);

        initAndWait();

        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(ONLINE));
        verify(service, times(2)).authenticate();
        verify(service, never()).signInAgain();
    }

    @Test
    void whenARefusalOfTheOldLifecycleArrivesAfterReinitializationThenTheNewLifecycleStillSignsIn() throws Exception {
        createHandler("secret", null);
        when(devices.refreshClient()).thenReturn(DEVICE_DATA).thenThrow(refused(450)).thenReturn(DEVICE_DATA);
        CountDownLatch playing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            playing.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw refused(450);
        }).when(devices).playSound("device");
        initAndWait();
        verify(callback, timeout(10_000)).statusUpdated(eq(bridge), eq(ONLINE));
        Thread command = new Thread(() -> assertDoesNotThrow(() -> handler.findMyDevice("device")));
        command.start();
        assertTrue(playing.await(10, TimeUnit.SECONDS));

        handler.dispose();
        handler.initialize();
        release.countDown();
        command.join(10_000);

        // the refusal of the old lifecycle must not use the sign-in of the new one
        verify(service, timeout(10_000)).signInAgain();
    }
}
