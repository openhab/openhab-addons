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
package org.openhab.binding.homeassistant.internal;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.types.util.UnitUtils;

/**
 * Resolves Home Assistant unit symbols to equivalent openHAB units.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public final class HomeAssistantUnits {
    private HomeAssistantUnits() {
    }

    public static @Nullable Unit<?> parseUnit(@Nullable String symbol) {
        if (symbol == null) {
            return null;
        }

        // Keep the scale in the unit so MQTT values, ranges, and steps stay in the device's units.
        return UnitUtils.parseUnit(switch (symbol) {
            case "ac" -> "ft²*43560";
            case "atm" -> "Pa*101325";
            case "BTU/(h⋅ft²)" -> "(W/ft²)*0.29307107";
            case "cbar" -> "kPa";
            case "CCF" -> "ft³*100";
            // A-weighting describes the measurement. The measured level is expressed in decibels.
            case "dBA" -> "dB";
            case "EB" -> "PB*1000";
            // PiB*1024 formats as KiPiB, which the parser cannot read back.
            case "EiB" -> "TiB*1048576";
            case "fl. oz." -> "ml*29.5735295625";
            case "Gcal" -> "kcal*1000000";
            case "GWh" -> "GW·h";
            case "inH₂O" -> "Pa*249.0889083333348";
            case "KiB" -> "kiB";
            case "KiB/s" -> "kiB/s";
            case "kWh/100km" -> "kWh/(km*100)";
            case "L" -> "l";
            case "L/h" -> "l/h";
            case "L/min" -> "l/min";
            case "L/s" -> "l/s";
            case "lb" -> "g*453.59237";
            case "Mcal" -> "kcal*1000";
            case "MCF" -> "ft³*1000";
            case "mg/dL" -> "mg/dl";
            case "mL" -> "ml";
            case "mL/s" -> "ml/s";
            case "mmol/L" -> "mmol/l";
            case "mVA" -> "VA/1000";
            case "mvar" -> "var/1000";
            case "mWh" -> "mW·h";
            case "oz" -> "g*28.349523125";
            case "pCi/L" -> "pCi/l";
            case "st" -> "g*6350.29318";
            case "thm" -> "MJ*105.4804";
            case "TWh" -> "TW·h";
            case "YB" -> "PB*1000000000";
            case "YiB" -> "PiB*1073741824";
            case "ZB" -> "PB*1000000";
            case "ZiB" -> "PiB*1048576";
            default -> symbol;
        });
    }
}
