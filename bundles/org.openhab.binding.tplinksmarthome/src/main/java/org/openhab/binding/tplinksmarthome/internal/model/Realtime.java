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
package org.openhab.binding.tplinksmarthome.internal.model;

import org.eclipse.jdt.annotation.Nullable;

/**
 * Data class for reading tp-Link Smart Plug energy monitoring.
 * Only getter methods as the values are set by gson based on the retrieved json.
 *
 * @author Hilbrand Bouwkamp - Initial contribution
 * @author Christopher Smith - Values the device doesn't report are null
 */
public class Realtime extends ErrorResponse {

    private static final int MILLIWATT_TO_WATT = 1000;
    private static final int MILLIAMP_TO_AMP = 1000;
    private static final int WATTHOUR_TO_KILOWATTHOUR = 1000;
    private static final int MILLIVOLT_TO_VOLT = 1000;

    // Null when the device doesn't report the value
    private @Nullable Double current;
    private @Nullable Double power;
    private @Nullable Double total;
    private @Nullable Double voltage;

    // JSON names used for v2 hardware
    private @Nullable Double currentMa;
    private @Nullable Double powerMw;
    private @Nullable Double totalWh;
    private @Nullable Double voltageMv;

    /**
     * @return current in A, or null if the device doesn't report it
     */
    public @Nullable Double getCurrent() {
        return scaled(currentMa, MILLIAMP_TO_AMP, current);
    }

    /**
     * @return power in W, or null if the device doesn't report it
     */
    public @Nullable Double getPower() {
        return scaled(powerMw, MILLIWATT_TO_WATT, power);
    }

    /**
     * @return total energy in kWh, or null if the device doesn't report it
     */
    public @Nullable Double getTotal() {
        return scaled(totalWh, WATTHOUR_TO_KILOWATTHOUR, total);
    }

    /**
     * @return voltage in V, or null if the device doesn't report it
     */
    public @Nullable Double getVoltage() {
        return scaled(voltageMv, MILLIVOLT_TO_VOLT, voltage);
    }

    private static @Nullable Double scaled(@Nullable Double v2Value, int divisor, @Nullable Double v1Value) {
        return v2Value != null ? Double.valueOf(v2Value / divisor) : v1Value;
    }

    @Override
    public String toString() {
        return "current:" + getCurrent() + ", power:" + getPower() + ", total:" + getTotal() + ", voltage:"
                + getVoltage() + super.toString();
    }
}
