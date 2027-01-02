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
package org.openhab.binding.teslafi.internal;

import java.util.HashSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * Lets a single missing value through as "no change". TeslaFi sends the navigation fields as null for one sample now
 * and then while a route is active; only a second missing value in a row clears the channel.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiNullFilter {

    private final Set<String> skipped = new HashSet<>();

    /**
     * @param channel the channel id
     * @param state the newly read state
     * @param previous the state the channel holds, null if it never had one
     * @return true if the state is to be published, false if this is the first missing value after a real one
     */
    public boolean accept(String channel, State state, @Nullable State previous) {
        if (state != UnDefType.UNDEF) {
            skipped.remove(channel);
            return true;
        }
        if (previous == null || previous == UnDefType.UNDEF) {
            return true;
        }
        return !skipped.add(channel);
    }

    public void reset() {
        skipped.clear();
    }
}
