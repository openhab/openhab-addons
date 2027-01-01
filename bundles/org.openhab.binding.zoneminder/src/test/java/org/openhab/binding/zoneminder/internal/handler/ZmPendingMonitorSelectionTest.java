/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.zoneminder.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.openhab.binding.zoneminder.internal.handler.ZmMonitorCache.State;
import org.openhab.binding.zoneminder.internal.handler.ZmPendingMonitorSelection.Request;
import org.openhab.binding.zoneminder.internal.handler.ZmPendingMonitorSelection.Resolution;

/**
 * @author Zachary Christiansen - Initial contribution
 */
class ZmPendingMonitorSelectionTest {

    private static final Monitor LIVING = new Monitor("1", "Living", "Mocord", "1", "Connected");
    private static final Monitor KNOX = new Monitor("2", "Knox", "Mocord", "1", "Connected");
    private static final Request VIDEO_1 = new Request("videoMonitorId", "videoUrl", "jpeg", "1");
    private static final Request VIDEO_2 = new Request("videoMonitorId", "videoUrl", "jpeg", "2");

    @Test
    void laterSelectionReplacesEarlierSelectionForTheSameChannel() {
        ZmPendingMonitorSelection pending = new ZmPendingMonitorSelection();
        pending.remember(VIDEO_1);
        pending.remember(VIDEO_2);

        assertThat(pending.snapshot(), is(List.of(VIDEO_2)));
    }

    @Test
    void selectionDuringAuthOutageAppliesOnSuccessfulPollWithoutAnotherCommand() {
        ZmPendingMonitorSelection pending = new ZmPendingMonitorSelection();
        pending.remember(VIDEO_2);

        State afterPoll = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING, KNOX));
        List<Resolution> resolutions = ZmPendingMonitorSelection.resolve(afterPoll, pending.snapshot());

        assertThat(resolutions, hasSize(1));
        assertThat(resolutions.get(0).usable(), is(true));
        assertThat(resolutions.get(0).request().id(), is("2"));
    }

    @Test
    void pendingSelectionIsRejectedAfterSuccessfulEmptyList() {
        ZmPendingMonitorSelection pending = new ZmPendingMonitorSelection();
        pending.remember(VIDEO_2);
        State empty = ZmMonitorCache.applyRefresh(State.unloaded(), List.of());

        List<Resolution> resolutions = ZmPendingMonitorSelection.resolve(empty, pending.snapshot());

        assertThat(resolutions.get(0).usable(), is(false));
    }
}
