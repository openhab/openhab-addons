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

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Partial set of values to change; null fields keep the unit's current value.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public final class Changes {
    public @Nullable Boolean power;
    public @Nullable String mode;
    public @Nullable Double targetTemperature;
    public @Nullable String fan;
    public @Nullable String vaneVertical;
    public @Nullable String vaneHorizontal;
    public @Nullable Boolean auto3d;

    public boolean isEmpty() {
        return power == null && mode == null && targetTemperature == null && fan == null && vaneVertical == null
                && vaneHorizontal == null && auto3d == null;
    }

    /** Sets power/mode from an HVAC mode ("off" or an operating mode). */
    public void hvacMode(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if ("off".equals(v)) {
            power = Boolean.FALSE;
        } else if (AirconState.isOneOf(v, AirconState.MODES)) {
            power = Boolean.TRUE;
            mode = v;
        } else {
            throw new IllegalArgumentException("hvac mode must be off or one of the modes: " + value);
        }
    }

    /** Copies the fields set in {@code other} over this one (later commands win). */
    public void merge(Changes other) {
        if (other.power != null) {
            power = other.power;
        }
        if (other.mode != null) {
            mode = other.mode;
        }
        if (other.targetTemperature != null) {
            targetTemperature = other.targetTemperature;
        }
        if (other.fan != null) {
            fan = other.fan;
        }
        if (other.vaneVertical != null) {
            vaneVertical = other.vaneVertical;
        }
        if (other.vaneHorizontal != null) {
            vaneHorizontal = other.vaneHorizontal;
        }
        if (other.auto3d != null) {
            auto3d = other.auto3d;
        }
    }

    /** Full command values: current state with these changes applied. */
    public AirconState applyTo(@Nullable AirconState current) {
        AirconState s = current != null ? current.copy() : new AirconState();
        Boolean p = power;
        String m = mode;
        Double t = targetTemperature;
        String f = fan;
        String vv = vaneVertical;
        String vh = vaneHorizontal;
        Boolean a3 = auto3d;
        if (p != null) {
            s.power = p;
        }
        if (m != null) {
            s.mode = m;
        }
        if (t != null) {
            s.targetTemperature = t;
        }
        if (f != null) {
            s.fan = f;
        }
        if (vv != null) {
            s.vaneVertical = vv;
        }
        if (vh != null) {
            s.vaneHorizontal = vh;
        }
        if (a3 != null) {
            s.auto3d = a3;
        }
        return s;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        append(sb, "power", power);
        append(sb, "mode", mode);
        append(sb, "target", targetTemperature);
        append(sb, "fan", fan);
        append(sb, "vaneV", vaneVertical);
        append(sb, "vaneH", vaneHorizontal);
        append(sb, "3d", auto3d);
        return sb.append('}').toString();
    }

    private static void append(StringBuilder sb, String k, @Nullable Object v) {
        if (v != null) {
            if (sb.length() > 1) {
                sb.append(", ");
            }
            sb.append(k).append('=').append(v);
        }
    }
}
