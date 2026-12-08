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
 * Immutable GPS location snapshot (from 4G Find My Landroid or RTK module).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record LocationState(@Nullable Double latitude, @Nullable Double longitude) {
    public static final LocationState EMPTY = new LocationState(null, null);

    public boolean isValid() {
        Double lat = latitude;
        Double lon = longitude;
        return lat != null && lon != null && (lat != 0.0 || lon != 0.0);
    }
}
