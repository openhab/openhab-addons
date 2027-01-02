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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.zendure.internal.api.ZendureReportDTO;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.Command;

/**
 * The {@link ZendureCommandConverter} converts a command to the properties that have to be written to the device.
 *
 * @author Michael Haener - Initial contribution
 */
@NonNullByDefault
class ZendureCommandConverter {

    private static final int AC_MODE_INPUT = 1;
    private static final int AC_MODE_OUTPUT = 2;

    private ZendureCommandConverter() {
    }

    /**
     * Converts a command.
     *
     * @param channelId the channel id including the group, such as <code>settings#min-level</code>
     * @param command the command
     * @param current the last reported properties of the device
     * @return the properties to write, or <code>null</code> if the channel is read-only or the value is not valid
     */
    static @Nullable Map<String, Integer> convert(String channelId, Command command,
            ZendureReportDTO.Properties current) {
        switch (channelId) {
            case GROUP_SETTINGS + "#" + CHANNEL_POWER_SETPOINT:
                Integer power = toInteger(command, Units.WATT);
                return power == null ? null : powerSetpoint(power, current);
            case GROUP_SETTINGS + "#" + CHANNEL_MAX_CHARGE_POWER:
                return inRange("chargeMaxLimit", toInteger(command, Units.WATT), 0, Integer.MAX_VALUE, 1);
            case GROUP_SETTINGS + "#" + CHANNEL_MIN_LEVEL:
                return inRange("minSoc", toInteger(command, Units.PERCENT), 0, 50, 10);
            case GROUP_SETTINGS + "#" + CHANNEL_MAX_LEVEL:
                return inRange("socSet", toInteger(command, Units.PERCENT), 70, 100, 10);
            case GROUP_SETTINGS + "#" + CHANNEL_SMART_MODE:
                return command instanceof OnOffType ? Map.of("smartMode", command == OnOffType.ON ? 1 : 0) : null;
            default:
                return null;
        }
    }

    /**
     * Mode and limits are written together, so the device never runs in a new mode with an old limit. The setpoint
     * changes often, so the smart mode is enabled to keep it out of the flash memory.
     */
    private static Map<String, Integer> powerSetpoint(int power, ZendureReportDTO.Properties current) {
        if (power == 0) {
            // Keep the mode, as changing it switches a relay
            return Map.of("smartMode", 1, "inputLimit", 0, "outputLimit", 0);
        }
        boolean charge = power < 0;
        Integer maximum = charge ? current.chargeMaxLimit : current.inverseMaxPower;
        int limit = maximum == null ? Math.abs(power) : Math.min(Math.abs(power), maximum);
        return Map.of("smartMode", 1, "acMode", charge ? AC_MODE_INPUT : AC_MODE_OUTPUT, "inputLimit",
                charge ? limit : 0, "outputLimit", charge ? 0 : limit);
    }

    private static @Nullable Map<String, Integer> inRange(String property, @Nullable Integer value, int min, int max,
            int factor) {
        return value == null || value < min || value > max ? null : Map.of(property, value * factor);
    }

    private static @Nullable Integer toInteger(Command command, Unit<?> unit) {
        BigDecimal value = null;
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity.toUnit(unit);
            value = converted == null ? null : converted.toBigDecimal();
        } else if (command instanceof DecimalType decimal) {
            value = decimal.toBigDecimal();
        }
        try {
            return value == null ? null : value.setScale(0, RoundingMode.HALF_UP).intValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }
}
