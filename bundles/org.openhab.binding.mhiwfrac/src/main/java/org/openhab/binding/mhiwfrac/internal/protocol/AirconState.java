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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Decoded unit state (one getAirconStat answer) or the full set of values for a command.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public final class AirconState {
    public static final String[] MODES = { "auto", "cool", "heat", "dry", "fan_only" };
    public static final String[] FANS = { "auto", "quiet", "low", "medium", "high" };
    public static final String[] VANES_VERTICAL = { "auto", "high", "up_mid", "middle", "down_mid" };
    public static final String[] VANES_HORIZONTAL = { "auto", "left", "left_mid", "center", "right_mid", "right",
            "wide", "spot" };

    public boolean power;
    public String mode = "auto";
    public String fan = "auto";
    public double targetTemperature;
    public String vaneVertical = "auto";
    public String vaneHorizontal = "auto";
    public boolean auto3d;
    public String errorCode = "00";
    public int modelNr;
    public boolean vacant;
    /** Indoor unit temperature (sensor in the housing), null if not reported. */
    public @Nullable Double indoorTemperature;
    public @Nullable Double outdoorTemperature;
    /** Energy of the current run in kWh (0.25 steps; reset by the unit at power-on). */
    public @Nullable Double energyRunKwh;
    /** Raw byte 12 of the state block (horizontal vane enable / 3D auto), null if absent. */
    public @Nullable Integer byte12;

    public AirconState copy() {
        AirconState s = new AirconState();
        s.power = power;
        s.mode = mode;
        s.fan = fan;
        s.targetTemperature = targetTemperature;
        s.vaneVertical = vaneVertical;
        s.vaneHorizontal = vaneHorizontal;
        s.auto3d = auto3d;
        s.errorCode = errorCode;
        s.modelNr = modelNr;
        s.vacant = vacant;
        s.indoorTemperature = indoorTemperature;
        s.outdoorTemperature = outdoorTemperature;
        s.energyRunKwh = energyRunKwh;
        s.byte12 = byte12;
        return s;
    }

    /** "off" when powered off, otherwise the operating mode. */
    public String hvacMode() {
        return power ? mode : "off";
    }

    public static boolean isOneOf(String value, String[] options) {
        for (String o : options) {
            if (o.equals(value)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "power=" + power + " mode=" + mode + " fan=" + fan + " target=" + targetTemperature + " vaneV="
                + vaneVertical + " vaneH=" + vaneHorizontal + " 3d=" + auto3d + " indoor=" + indoorTemperature
                + " outdoor=" + outdoorTemperature + " energyRun=" + energyRunKwh + " error=" + errorCode;
    }
}
