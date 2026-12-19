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
package org.openhab.binding.lutron.internal.radiora.protocol;

import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Feedback that gives the state of all zones
 * <p>
 * <b>Syntax:</b>
 *
 * <pre>
 * {@code
 * ZMP,<Zone States>
 * }
 * </pre>
 *
 * <b>Example:</b>
 * <p>
 * Zones 2 and 9 are ON, all others are OFF, and Zones 31 and 32 are unassigned.
 * In a bridged system, a system parameter S1 or S2 will be appended.
 *
 * <pre>
 * ZMP,010000001000000000000000000000XX
 * ZMP,00100000010000000000000000000000,S2
 * </pre>
 *
 * @author Jeff Lauterbach - Initial Contribution
 *
 */
@NonNullByDefault
public class ZoneMapFeedback extends RadioRAFeedback {
    private static final Pattern ZONE_STATES_PATTERN = Pattern.compile("[01X]{32}");

    private String zoneStates; // 32 bit String of (0,1,X)
    private int system; // 1 or 2, or 0 for none

    public ZoneMapFeedback(String msg) {
        String[] params = parse(msg, 1, 2);

        zoneStates = params[1].trim();
        // A map with a dropped character would give every later zone its neighbor's state
        if (!ZONE_STATES_PATTERN.matcher(zoneStates).matches()) {
            throw new IllegalArgumentException("Zone map is not 32 characters of 0, 1 or X: " + zoneStates);
        }

        system = params.length > 2 ? parseSystem(params[2]) : 0;
    }

    public String getZoneStates() {
        return zoneStates;
    }

    public char getZoneValue(int zone) {
        if (zone < 1 || zone > zoneStates.length()) {
            return 'X';
        }

        return zoneStates.charAt(zone - 1);
    }

    public int getSystem() {
        return system;
    }
}
