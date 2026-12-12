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
package org.openhab.binding.e3dc.internal;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.types.CommandOption;

/**
 * The reserve and manual charge choices follow the energy the battery reports.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class E3DCCommandOptions {

    /** The reserve is a figure the user picks, so it steps in whole kilowatt hours. */
    private static final int RESERVE_STEP_WH = 1000;

    /** The manual charge is started for a rough amount of energy, so it steps in half kilowatt hours. */
    private static final int MANUAL_CHARGE_STEP_WH = 500;

    /** The highest reserve the choice list offers, far above any home battery, so a bad report cannot grow it. */
    private static final int MAX_RESERVE_WH = 100_000;

    private static final int MAX_MANUAL_CHARGE_WH = 100_000;

    private E3DCCommandOptions() {
    }

    /** The reserve values from zero up to the energy the device accepts, in whole kilowatt hours. */
    public static List<CommandOption> reserve(double maxWh) {
        List<CommandOption> options = new ArrayList<>();
        if (!isPlausibleEnergy(maxWh)) {
            return options;
        }
        int limit = (int) Math.min(maxWh, MAX_RESERVE_WH);
        for (int wh = 0; wh <= limit; wh += RESERVE_STEP_WH) {
            options.add(option(wh / 1000 + " kWh"));
        }
        return options;
    }

    /** The manual charge values from half a kilowatt hour up to the energy the battery holds. */
    public static List<CommandOption> manualCharge(double maxWh) {
        List<CommandOption> options = new ArrayList<>();
        if (!isPlausibleEnergy(maxWh)) {
            return options;
        }
        int limit = (int) Math.min(maxWh, MAX_MANUAL_CHARGE_WH);
        for (int wh = MANUAL_CHARGE_STEP_WH; wh <= limit; wh += MANUAL_CHARGE_STEP_WH) {
            options.add(option(wh + " Wh"));
        }
        return options;
    }

    private static boolean isPlausibleEnergy(double maxWh) {
        return Double.isFinite(maxWh) && maxWh >= 0;
    }

    private static CommandOption option(String value) {
        return new CommandOption(value, value);
    }
}
