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
 * Immutable accessory/module settings snapshot (torque, ACS, off-limits, position light, cutting height, border cut).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record ModuleState(@Nullable Integer torque, @Nullable Boolean acsEnabled, @Nullable Boolean offLimitsEnabled,
        @Nullable Boolean offLimitsShortcut, @Nullable Boolean positionLightEnabled, @Nullable Integer cuttingHeightMm,
        @Nullable Boolean cutOverBorder, @Nullable Integer borderDistanceMm) {

    public static final ModuleState EMPTY = new ModuleState(null, null, null, null, null, null, null, null);
}
