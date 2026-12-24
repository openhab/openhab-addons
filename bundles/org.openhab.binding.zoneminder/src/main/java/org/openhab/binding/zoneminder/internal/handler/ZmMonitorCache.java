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

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Policy for the bridge monitor list used to validate stream-URL commands.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
final class ZmMonitorCache {

    private ZmMonitorCache() {
    }

    /**
     * Keep the last successful monitor list when a refresh returns nothing.
     * An empty result is how the bridge reports HTTP, parse, and auth failures.
     */
    static List<Monitor> applyRefresh(List<Monitor> previous, List<Monitor> refreshed) {
        return refreshed.isEmpty() ? previous : refreshed;
    }

    /**
     * Unknown IDs are rejected only after at least one successful refresh.
     * An empty cache must not treat a still-valid ID as invalid.
     */
    static boolean isUsableMonitorId(List<Monitor> monitors, String id) {
        if (id.isBlank()) {
            return false;
        }
        if (monitors.isEmpty()) {
            return true;
        }
        return monitors.stream().anyMatch(monitor -> id.equals(monitor.getId()));
    }
}
