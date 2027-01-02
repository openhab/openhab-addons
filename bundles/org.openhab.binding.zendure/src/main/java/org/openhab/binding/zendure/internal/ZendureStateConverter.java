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
package org.openhab.binding.zendure.internal;

import static org.openhab.binding.zendure.internal.ZendureBindingConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * The {@link ZendureStateConverter} converts a report to channel states. Missing and unknown values become
 * {@link UnDefType#UNDEF}.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
class ZendureStateConverter {

    private static final Map<Integer, String> BATTERY_STATES = Map.of(0, "STANDBY", 1, "CHARGING", 2, "DISCHARGING");
    private static final Map<Integer, String> LIMIT_STATES = Map.of(0, "NORMAL", 1, "CHARGE_LIMIT", 2,
            "DISCHARGE_LIMIT");
    private static final Map<Integer, String> AC_MODES = Map.of(1, "INPUT", 2, "OUTPUT");

    private ZendureStateConverter() {
    }

    /**
     * Converts a report.
     *
     * @param report the report, which must contain properties
     * @return the states by channel id including the group, such as <code>battery#level</code>
     */
    static Map<String, State> convert(ZendureReportDTO report) {
        Map<String, State> states = new HashMap<>();
        ZendureReportDTO.Properties p = report.properties;

        put(states, GROUP_BATTERY, CHANNEL_LEVEL, quantity(p.electricLevel, 1, Units.PERCENT));
        put(states, GROUP_BATTERY, CHANNEL_STATE, option(p.packState, BATTERY_STATES));
        put(states, GROUP_BATTERY, CHANNEL_LIMIT_STATE, option(p.socLimit, LIMIT_STATES));
        put(states, GROUP_BATTERY, CHANNEL_CALIBRATING, onOff(p.socStatus));
        put(states, GROUP_BATTERY, CHANNEL_HEATING, onOff(p.heatState));
        put(states, GROUP_BATTERY, CHANNEL_VOLTAGE, quantity(p.batVolt, 100, Units.VOLT));

        put(states, GROUP_POWER, CHANNEL_GRID_INPUT, quantity(p.gridInputPower, 1, Units.WATT));
        put(states, GROUP_POWER, CHANNEL_HOME_OUTPUT, quantity(p.outputHomePower, 1, Units.WATT));
        put(states, GROUP_POWER, CHANNEL_BATTERY_CHARGE, quantity(p.outputPackPower, 1, Units.WATT));
        put(states, GROUP_POWER, CHANNEL_BATTERY_DISCHARGE, quantity(p.packInputPower, 1, Units.WATT));
        put(states, GROUP_POWER, CHANNEL_SOLAR_INPUT, quantity(p.solarInputPower, 1, Units.WATT));
        put(states, GROUP_POWER, CHANNEL_OFF_GRID, quantity(p.gridOffPower, 1, Units.WATT));

        put(states, GROUP_SETTINGS, CHANNEL_POWER_SETPOINT, powerSetpoint(p));
        put(states, GROUP_SETTINGS, CHANNEL_AC_MODE, option(p.acMode, AC_MODES));
        put(states, GROUP_SETTINGS, CHANNEL_INPUT_LIMIT, quantity(p.inputLimit, 1, Units.WATT));
        put(states, GROUP_SETTINGS, CHANNEL_OUTPUT_LIMIT, quantity(p.outputLimit, 1, Units.WATT));
        put(states, GROUP_SETTINGS, CHANNEL_MAX_CHARGE_POWER, quantity(p.chargeMaxLimit, 1, Units.WATT));
        put(states, GROUP_SETTINGS, CHANNEL_MAX_OUTPUT_POWER, quantity(p.inverseMaxPower, 1, Units.WATT));
        // The API documentation says %, but devices report 0.1 %
        put(states, GROUP_SETTINGS, CHANNEL_MIN_LEVEL, quantity(p.minSoc, 10, Units.PERCENT));
        put(states, GROUP_SETTINGS, CHANNEL_MAX_LEVEL, quantity(p.socSet, 10, Units.PERCENT));
        put(states, GROUP_SETTINGS, CHANNEL_SMART_MODE, onOff(p.smartMode));

        put(states, GROUP_DEVICE, CHANNEL_TEMPERATURE, temperature(p.hyperTmp));
        put(states, GROUP_DEVICE, CHANNEL_RSSI, quantity(p.rssi, 1, Units.DECIBEL_MILLIWATTS));
        put(states, GROUP_DEVICE, CHANNEL_ERROR, onOff(p.isError));
        put(states, GROUP_DEVICE, CHANNEL_FAULT_LEVEL,
                p.faultLevel == null ? UnDefType.UNDEF : new DecimalType(p.faultLevel));

        List<ZendureReportDTO.Pack> packs = report.packData;
        if (packs != null) {
            for (int i = 0; i < packs.size(); i++) {
                convertPack(states, GROUP_PACK_PREFIX + (i + 1), packs.get(i));
            }
        }
        return states;
    }

    private static void convertPack(Map<String, State> states, String group, ZendureReportDTO.Pack pack) {
        put(states, group, CHANNEL_LEVEL, quantity(pack.socLevel, 1, Units.PERCENT));
        put(states, group, CHANNEL_STATE, option(pack.state, BATTERY_STATES));
        put(states, group, CHANNEL_POWER, quantity(pack.power, 1, Units.WATT));
        put(states, group, CHANNEL_VOLTAGE, quantity(pack.totalVol, 100, Units.VOLT));
        // The current is a signed 16 bit value, but it is reported as an unsigned one
        put(states, group, CHANNEL_CURRENT,
                quantity(pack.batcur == null ? null : (int) pack.batcur.shortValue(), 10, Units.AMPERE));
        put(states, group, CHANNEL_MAX_TEMPERATURE, temperature(pack.maxTemp));
        put(states, group, CHANNEL_MIN_CELL_VOLTAGE, quantity(pack.minVol, 100, Units.VOLT));
        put(states, group, CHANNEL_MAX_CELL_VOLTAGE, quantity(pack.maxVol, 100, Units.VOLT));
        put(states, group, CHANNEL_HEATING, onOff(pack.heatState));
    }

    /** Positive values supply the home and negative values charge the battery. */
    private static State powerSetpoint(ZendureReportDTO.Properties p) {
        String mode = p.acMode == null ? null : AC_MODES.get(p.acMode);
        if ("INPUT".equals(mode)) {
            return quantity(p.inputLimit == null ? null : -p.inputLimit, 1, Units.WATT);
        }
        return "OUTPUT".equals(mode) ? quantity(p.outputLimit, 1, Units.WATT) : UnDefType.UNDEF;
    }

    private static void put(Map<String, State> states, String group, String channel, State state) {
        states.put(group + "#" + channel, state);
    }

    private static State quantity(@Nullable Integer value, int divisor, Unit<?> unit) {
        return value == null ? UnDefType.UNDEF : new QuantityType<>(value / (double) divisor, unit);
    }

    /** Temperatures are reported in 0.1 K, with 0 °C defined as 2731 by the API documentation. */
    private static State temperature(@Nullable Integer value) {
        return value == null ? UnDefType.UNDEF : new QuantityType<>((value - 2731) / 10.0, SIUnits.CELSIUS);
    }

    private static State option(@Nullable Integer value, Map<Integer, String> options) {
        String option = value == null ? null : options.get(value);
        return option == null ? UnDefType.UNDEF : new StringType(option);
    }

    private static State onOff(@Nullable Integer value) {
        return value == null ? UnDefType.UNDEF : OnOffType.from(value != 0);
    }
}
