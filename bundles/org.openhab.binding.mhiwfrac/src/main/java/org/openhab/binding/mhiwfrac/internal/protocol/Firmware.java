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
package org.openhab.binding.mhiwfrac.internal.protocol;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Firmware versions from a getAirconStat answer ("" when absent).
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public final class Firmware {
    // Firmware rule as applied by the official app.
    private static final int ZT_MODEL_NR = 3;
    private static final int ZT_WIRELESS_V2_MIN = 40;
    private static final int[][] MCU_V2_RANGES = { { 140, 199 }, { 220, 299 } };

    public final String firmType;
    public final String wireless;
    public final String mcu;

    public Firmware(@Nullable String firmType, @Nullable String wireless, @Nullable String mcu) {
        this.firmType = firmType == null ? "" : firmType;
        this.wireless = wireless == null ? "" : wireless;
        this.mcu = mcu == null ? "" : mcu;
    }

    public boolean isEmpty() {
        return firmType.isEmpty() && wireless.isEmpty() && mcu.isEmpty();
    }

    /**
     * Account management the firmware calls for, as the official app decides it.
     * ZT series (model 3): V2 from wireless 40. Others: V2 for MCU 140-199 / 220-299.
     * Anything not readable as a number stays V1.
     */
    public AccountMode accountMode(@Nullable Integer modelNr) {
        if (modelNr != null && modelNr == ZT_MODEL_NR) {
            Integer w = number(wireless);
            return w != null && w >= ZT_WIRELESS_V2_MIN ? AccountMode.V2 : AccountMode.V1;
        }
        Integer m = number(mcu);
        if (m != null) {
            for (int[] r : MCU_V2_RANGES) {
                if (m >= r[0] && m <= r[1]) {
                    return AccountMode.V2;
                }
            }
        }
        return AccountMode.V1;
    }

    private static @Nullable Integer number(String value) {
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return o instanceof Firmware f && firmType.equals(f.firmType) && wireless.equals(f.wireless)
                && mcu.equals(f.mcu);
    }

    @Override
    public int hashCode() {
        return Objects.hash(firmType, wireless, mcu);
    }

    @Override
    public String toString() {
        return (firmType.isEmpty() ? "?" : firmType) + " " + wireless + "/" + mcu;
    }
}
