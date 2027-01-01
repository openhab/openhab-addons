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

import java.util.List;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Policy for the bridge monitor list used to validate stream-URL commands.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
final class ZmMonitorCache {

    private static final Pattern MONITOR_ID = Pattern.compile("[1-9][0-9]*");

    private ZmMonitorCache() {
    }

    /**
     * Snapshot of the last successfully loaded monitor list.
     * {@code loaded} is false until the first successful fetch, including a successful empty list.
     */
    record State(List<Monitor> monitors, boolean loaded) {
        static State unloaded() {
            return new State(List.of(), false);
        }
    }

    /**
     * Keep the previous list when the fetch failed ({@code refreshed == null}).
     * A successful empty list is applied so deleted monitors are not kept.
     */
    static State applyRefresh(State previous, @Nullable List<Monitor> refreshed) {
        if (refreshed == null) {
            return previous;
        }
        return new State(List.copyOf(refreshed), true);
    }

    /**
     * Monitor IDs are ZoneMinder autoincrement integers.
     * Membership is checked only after a successful fetch; until then any positive decimal ID is allowed.
     */
    static boolean isUsableMonitorId(State state, String id) {
        if (!MONITOR_ID.matcher(id).matches()) {
            return false;
        }
        if (!state.loaded()) {
            return true;
        }
        return state.monitors().stream().anyMatch(monitor -> id.equals(monitor.getId()));
    }
}
