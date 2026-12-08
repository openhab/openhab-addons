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
package org.openhab.binding.samsungtv.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.Queue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link PowerCheck}
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class PowerCheckTest {

    private final Queue<Runnable> queuedChecks = new ArrayDeque<>();
    private boolean online = true;
    private boolean powerOn = false;
    private boolean artModeTv = false;
    private boolean tvIsOn = false;
    private boolean goesOfflineDuringRead = false;
    private int reads = 0;
    private int powerUpdates = 0;

    private final PowerCheck powerCheck = new PowerCheck(this, queuedChecks::add, () -> online && !powerOn,
            () -> artModeTv, () -> {
                reads++;
                online = !goesOfflineDuringRead;
                return tvIsOn;
            }, () -> {
                powerUpdates++;
                powerOn = true;
            });

    private void runQueuedChecks() {
        while (!queuedChecks.isEmpty()) {
            queuedChecks.remove().run();
        }
    }

    @Test
    public void announcementWhilePowerIsOffSetsPowerOnWhenTheTvReportsOn() {
        tvIsOn = true;
        powerCheck.announced();
        runQueuedChecks();
        assertTrue(powerOn);
    }

    @Test
    public void announcementOfATvInStandbyUpdatesNothing() {
        powerCheck.announced();
        runQueuedChecks();
        assertEquals(1, reads);
        assertEquals(0, powerUpdates);
    }

    @Test
    public void announcementOfATvWithArtModeReadsNothing() {
        artModeTv = true;
        tvIsOn = true;
        powerCheck.announced();
        assertTrue(queuedChecks.isEmpty());
    }

    @Test
    public void announcementWhilePowerIsOnReadsNothing() {
        powerOn = true;
        powerCheck.announced();
        assertTrue(queuedChecks.isEmpty());
    }

    @Test
    public void announcementWhileTheThingIsOfflineReadsNothing() {
        online = false;
        powerCheck.announced();
        assertTrue(queuedChecks.isEmpty());
    }

    @Test
    public void burstOfAnnouncementsGivesOneRead() {
        powerCheck.announced();
        powerCheck.announced();
        powerCheck.announced();
        runQueuedChecks();
        assertEquals(1, reads);
    }

    @Test
    public void announcementAfterACheckIsReadAgain() {
        powerCheck.announced();
        runQueuedChecks();
        tvIsOn = true;
        powerCheck.announced();
        runQueuedChecks();
        assertEquals(2, reads);
        assertTrue(powerOn);
    }

    @Test
    public void powerSwitchedOnBeforeTheQueuedCheckRunsIsNotReadAgain() {
        powerCheck.announced();
        powerOn = true;
        runQueuedChecks();
        assertEquals(0, reads);
    }

    @Test
    public void thingGoingOfflineDuringTheReadDropsTheResult() {
        tvIsOn = true;
        goesOfflineDuringRead = true;
        powerCheck.announced();
        runQueuedChecks();
        assertEquals(1, reads);
        assertEquals(0, powerUpdates);
    }

    @Test
    public void tvFoundOnWhileTheThingIsOnlineWithPowerOffSetsPowerOn() {
        powerCheck.foundOn(() -> powerOn = true);
        assertEquals(1, powerUpdates);
    }

    @Test
    public void tvFoundOnWithArtModeInItsSettingsUpdatesNothing() {
        powerCheck.foundOn(() -> artModeTv = true);
        assertEquals(0, powerUpdates);
    }

    @Test
    public void tvFoundOnWhileTheThingIsOfflineUpdatesNothing() {
        online = false;
        powerCheck.foundOn(() -> powerOn = true);
        assertEquals(0, powerUpdates);
    }
}
