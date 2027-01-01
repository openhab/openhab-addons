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
package org.openhab.binding.worxlandroid.internal.model;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Immutable battery telemetry snapshot.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record BatteryState(@Nullable Double temperature, @Nullable Double voltage, @Nullable Integer level,
        @Nullable Boolean charging, @Nullable Integer totalCycles, int cyclesReset) {

    public static final BatteryState EMPTY = new BatteryState(null, null, null, null, null, 0);

    public @Nullable Integer getCurrentCycles() {
        Integer total = totalCycles;
        return total != null ? Math.max(0, total - cyclesReset) : null;
    }
}
