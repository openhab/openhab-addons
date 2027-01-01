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
 * Immutable mower statistics and blade usage snapshot.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record MetricsState(@Nullable Integer totalBladeTime, int bladeTimeReset, @Nullable Integer totalDistance,
        @Nullable Integer totalWorkTime) {

    public static final MetricsState EMPTY = new MetricsState(null, 0, null, null);

    public @Nullable Integer getCurrentBladeTime() {
        Integer total = totalBladeTime;
        return total != null ? Math.max(0, total - bladeTimeReset) : null;
    }
}
