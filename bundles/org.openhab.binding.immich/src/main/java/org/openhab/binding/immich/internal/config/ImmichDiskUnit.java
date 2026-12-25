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
package org.openhab.binding.immich.internal.config;

import java.util.Locale;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.dimension.DataAmount;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;

/**
 * Display unit for Immich disk-size channels.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public enum ImmichDiskUnit {

    B(Units.BYTE),
    MB(Units.MEGABYTE),
    GB(Units.GIGABYTE),
    TB(Units.TERABYTE);

    private final Unit<DataAmount> unit;

    ImmichDiskUnit(Unit<DataAmount> unit) {
        this.unit = unit;
    }

    public static ImmichDiskUnit fromConfig(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return GB;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return GB;
        }
    }

    public QuantityType<DataAmount> ofBytes(long bytes) {
        QuantityType<DataAmount> raw = new QuantityType<>(bytes, Units.BYTE);
        @Nullable
        QuantityType<DataAmount> converted = raw.toUnit(unit);
        return converted != null ? converted : raw;
    }
}
