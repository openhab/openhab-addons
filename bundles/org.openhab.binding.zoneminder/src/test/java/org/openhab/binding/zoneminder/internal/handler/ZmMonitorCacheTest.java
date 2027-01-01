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
import static org.hamcrest.Matchers.is;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.openhab.binding.zoneminder.internal.handler.ZmMonitorCache.State;

/**
 * @author Zachary Christiansen - Initial contribution
 */
class ZmMonitorCacheTest {

    private static final Monitor LIVING = new Monitor("1", "Living", "Mocord", "1", "Connected");
    private static final Monitor KNOX = new Monitor("2", "Knox", "Mocord", "1", "Connected");

    @Test
    void failedRefreshKeepsPreviousMonitors() {
        State previous = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING, KNOX));

        State applied = ZmMonitorCache.applyRefresh(previous, null);

        assertThat(applied, is(previous));
        assertThat(applied.loaded(), is(true));
        assertThat(applied.monitors(), is(List.of(LIVING, KNOX)));
    }

    @Test
    void successfulRefreshReplacesPreviousMonitors() {
        State previous = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING));
        List<Monitor> refreshed = List.of(KNOX);

        State applied = ZmMonitorCache.applyRefresh(previous, refreshed);

        assertThat(applied.loaded(), is(true));
        assertThat(applied.monitors(), is(refreshed));
    }

    @Test
    void successfulEmptyListClearsPreviousMonitors() {
        State previous = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING, KNOX));

        State applied = ZmMonitorCache.applyRefresh(previous, List.of());

        assertThat(applied.loaded(), is(true));
        assertThat(applied.monitors().isEmpty(), is(true));
        assertThat(ZmMonitorCache.isUsableMonitorId(applied, "1"), is(false));
    }

    @Test
    void knownMonitorIdIsUsableAfterSuccessfulRefresh() {
        State state = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING, KNOX));

        assertThat(ZmMonitorCache.isUsableMonitorId(state, "2"), is(true));
    }

    @Test
    void unknownMonitorIdIsRejectedAfterSuccessfulRefresh() {
        State state = ZmMonitorCache.applyRefresh(State.unloaded(), List.of(LIVING, KNOX));

        assertThat(ZmMonitorCache.isUsableMonitorId(state, "4"), is(false));
    }

    @Test
    void unloadedCacheAllowsPositiveDecimalMonitorId() {
        assertThat(ZmMonitorCache.isUsableMonitorId(State.unloaded(), "1"), is(true));
        assertThat(ZmMonitorCache.isUsableMonitorId(State.unloaded(), "18"), is(true));
    }

    @Test
    void monitorIdMustBePositiveDecimal() {
        State unloaded = State.unloaded();
        State loaded = ZmMonitorCache.applyRefresh(unloaded, List.of(LIVING));

        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, " "), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, ""), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, "0"), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, "01"), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, "abc"), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(unloaded, "2a"), is(false));
        assertThat(ZmMonitorCache.isUsableMonitorId(loaded, ""), is(false));
    }
}
