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
package org.openhab.binding.zoneminder.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * @author Zachary Christiansen - Initial contribution
 */
class ZmMonitorCacheTest {

    private static final Monitor LIVING = new Monitor("1", "Living", "Mocord", "1", "Connected");
    private static final Monitor KNOX = new Monitor("2", "Knox", "Mocord", "1", "Connected");

    @Test
    void emptyRefreshKeepsPreviousMonitors() {
        List<Monitor> previous = List.of(LIVING, KNOX);

        List<Monitor> applied = ZmMonitorCache.applyRefresh(previous, List.of());

        assertThat(applied, sameInstance(previous));
    }

    @Test
    void successfulRefreshReplacesPreviousMonitors() {
        List<Monitor> previous = List.of(LIVING);
        List<Monitor> refreshed = List.of(KNOX);

        List<Monitor> applied = ZmMonitorCache.applyRefresh(previous, refreshed);

        assertThat(applied, sameInstance(refreshed));
    }

    @Test
    void knownMonitorIdIsUsableAfterSuccessfulRefresh() {
        assertThat(ZmMonitorCache.isUsableMonitorId(List.of(LIVING, KNOX), "2"), is(true));
    }

    @Test
    void unknownMonitorIdIsRejectedAfterSuccessfulRefresh() {
        assertThat(ZmMonitorCache.isUsableMonitorId(List.of(LIVING, KNOX), "4"), is(false));
    }

    @Test
    void emptyCacheDoesNotRejectAMonitorId() {
        assertThat(ZmMonitorCache.isUsableMonitorId(List.of(), "1"), is(true));
    }

    @Test
    void blankMonitorIdIsNeverUsable() {
        assertThat(ZmMonitorCache.isUsableMonitorId(List.of(), " "), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(List.of(LIVING), ""), is(false));
    }
}
