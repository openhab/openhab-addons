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
package org.openhab.binding.modbus.stiebeleltron.internal.parser;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeBlockAllWpm;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeBlockAllWpm.HeatPumpEnergyRuntimeInfo;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeControlAllWpm;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeControlAllWpm.EnergyRuntimeFeatureKeys;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeControlAllWpm.EnergyRuntimeHpFeature;
import org.openhab.binding.modbus.stiebeleltron.internal.dto.EnergyRuntimeControlAllWpm.EnergyRuntimeHpFeatureKeys;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;

/**
 * Parses runtime data from modbus energy data set of a WPM compatible heat pump into an Runtime Block
 *
 * @author Thomas Burri - Initial contribution
 *
 */
@NonNullByDefault
public class EnergyRuntimeBlockAllWpmParser extends AbstractBaseParser {

    /** Number of registers shared by all heat pumps */
    public static final int COMMON_LENGTH = 22;
    /** Number of registers of heat pump 1 */
    public static final int FIRST_HEAT_PUMP_LENGTH = 26;
    /** Number of registers of each further heat pump, which lack the values of the electric reheating (NHZ) */
    public static final int ADDITIONAL_HEAT_PUMP_LENGTH = 19;

    /**
     * Parses the common energy and runtime values and, if configured, those of heat pump 1
     */
    public EnergyRuntimeBlockAllWpm parse(ModbusRegisterArray raw, EnergyRuntimeControlAllWpm control) {
        EnergyRuntimeBlockAllWpm block = new EnergyRuntimeBlockAllWpm(Math.min(control.hpEgRtList.length, 1));

        // Common Production
        block.productionHeatToday = extractUInt16(raw, 0, (short) 0);
        block.productionHeatTotalLow = extractUInt16(raw, 1, (short) 0);
        block.productionHeatTotalHigh = extractUInt16(raw, 2, (short) 0);
        block.productionWaterToday = extractUInt16(raw, 3, (short) 0);
        block.productionWaterTotalLow = extractUInt16(raw, 4, (short) 0);
        block.productionWaterTotalHigh = extractUInt16(raw, 5, (short) 0);

        block.productionNhzHeatingTotalLow = extractUInt16(raw, 6, (short) 0);
        block.productionNhzHeatingTotalHigh = extractUInt16(raw, 7, (short) 0);
        block.productionNhzHotwaterTotalLow = extractUInt16(raw, 8, (short) 0);
        block.productionNhzHotwaterTotalHigh = extractUInt16(raw, 9, (short) 0);

        // Common Consumption
        block.consumptionHeatToday = extractUInt16(raw, 10, (short) 0);
        block.consumptionHeatTotalLow = extractUInt16(raw, 11, (short) 0);
        block.consumptionHeatTotalHigh = extractUInt16(raw, 12, (short) 0);
        block.consumptionWaterToday = extractUInt16(raw, 13, (short) 0);
        block.consumptionWaterTotalLow = extractUInt16(raw, 14, (short) 0);
        block.consumptionWaterTotalHigh = extractUInt16(raw, 15, (short) 0);

        // Common Runtime
        if (control.featureAvailable(EnergyRuntimeFeatureKeys.COMMON_RUNTIMES)) {
            block.runtimeCompressorHeating = extractUInt16(raw, 16, (short) 0);
            if (block.runtimeCompressorHeating == 32768) {
                control.setFeatureAvailable(EnergyRuntimeFeatureKeys.COMMON_RUNTIMES, false);
            } else {
                block.runtimeCompressorHotwater = extractUInt16(raw, 17, (short) 0);
                block.runtimeNhz1 = extractUInt16(raw, 19, (short) 0);
                block.runtimeNhz2 = extractUInt16(raw, 20, (short) 0);
                block.runtimeNhz12 = extractUInt16(raw, 21, (short) 0);
            }
        }

        if (control.featureAvailable(EnergyRuntimeFeatureKeys.COMMON_COOLING_RUNTIME)) {
            block.runtimeCompressorCooling = extractUInt16(raw, 18, (short) 0);
            if (block.runtimeCompressorCooling == 32768) {
                control.setFeatureAvailable(EnergyRuntimeFeatureKeys.COMMON_COOLING_RUNTIME, false);
            }
        }

        if (block.heatPumps.length > 0) {
            EnergyRuntimeHpFeature features = control.hpEgRtList[0];
            HeatPumpEnergyRuntimeInfo heatPump = block.heatPumps[0];
            parseProduction(raw, COMMON_LENGTH, heatPump);
            heatPump.productionNhzHeatingTotalLow = extractUInt16(raw, 28, 0);
            heatPump.productionNhzHeatingTotalHigh = extractUInt16(raw, 29, 0);
            heatPump.productionNhzHotwaterTotalLow = extractUInt16(raw, 30, 0);
            heatPump.productionNhzHotwaterTotalHigh = extractUInt16(raw, 31, 0);
            parseConsumptionAndRuntimes(raw, 32, heatPump, features);

            if (features.featureAvailable(EnergyRuntimeHpFeatureKeys.NHZ_RUNTIMES)) {
                heatPump.runtimeNhz1 = extractUInt16(raw, 45, 0);
                if (heatPump.runtimeNhz1 == 32768) {
                    features.setFeatureAvailable(EnergyRuntimeHpFeatureKeys.NHZ_RUNTIMES, false);
                } else {
                    heatPump.runtimeNhz2 = extractUInt16(raw, 46, 0);
                    heatPump.runtimeNhz12 = extractUInt16(raw, 47, 0);
                }
            }
        }
        return block;
    }

    /**
     * Parses the energy and runtime values of heat pumps 2 to 6
     *
     * @param raw the registers starting at the first value of heat pump 2
     * @param control the features of all heat pumps, including the first one
     * @return the values, starting with heat pump 2
     */
    public HeatPumpEnergyRuntimeInfo[] parseAdditionalHeatPumps(ModbusRegisterArray raw,
            EnergyRuntimeControlAllWpm control) {
        HeatPumpEnergyRuntimeInfo[] heatPumps = new EnergyRuntimeBlockAllWpm(control.hpEgRtList.length - 1).heatPumps;
        for (int idx = 0; idx < heatPumps.length; idx++) {
            EnergyRuntimeHpFeature features = control.hpEgRtList[idx + 1];
            features.setFeatureAvailable(EnergyRuntimeHpFeatureKeys.NHZ_ENERGY, false);
            features.setFeatureAvailable(EnergyRuntimeHpFeatureKeys.NHZ_RUNTIMES, false);

            int offset = idx * ADDITIONAL_HEAT_PUMP_LENGTH;
            parseProduction(raw, offset, heatPumps[idx]);
            parseConsumptionAndRuntimes(raw, offset + 6, heatPumps[idx], features);
        }
        return heatPumps;
    }

    private void parseProduction(ModbusRegisterArray raw, int offset, HeatPumpEnergyRuntimeInfo heatPump) {
        heatPump.productionHeatToday = extractUInt16(raw, offset, 0);
        heatPump.productionHeatTotalLow = extractUInt16(raw, offset + 1, 0);
        heatPump.productionHeatTotalHigh = extractUInt16(raw, offset + 2, 0);
        heatPump.productionWaterToday = extractUInt16(raw, offset + 3, 0);
        heatPump.productionWaterTotalLow = extractUInt16(raw, offset + 4, 0);
        heatPump.productionWaterTotalHigh = extractUInt16(raw, offset + 5, 0);
    }

    private void parseConsumptionAndRuntimes(ModbusRegisterArray raw, int offset, HeatPumpEnergyRuntimeInfo heatPump,
            EnergyRuntimeHpFeature features) {
        heatPump.consumptionHeatToday = extractUInt16(raw, offset, 0);
        heatPump.consumptionHeatTotalLow = extractUInt16(raw, offset + 1, 0);
        heatPump.consumptionHeatTotalHigh = extractUInt16(raw, offset + 2, 0);
        heatPump.consumptionWaterToday = extractUInt16(raw, offset + 3, 0);
        heatPump.consumptionWaterTotalLow = extractUInt16(raw, offset + 4, 0);
        heatPump.consumptionWaterTotalHigh = extractUInt16(raw, offset + 5, 0);

        if (features.featureAvailable(EnergyRuntimeHpFeatureKeys.RUNTIMES)) {
            heatPump.runtimeCompressor1Heating = extractUInt16(raw, offset + 6, 0);
            if (heatPump.runtimeCompressor1Heating == 32768) {
                features.setFeatureAvailable(EnergyRuntimeHpFeatureKeys.RUNTIMES, false);
            } else {
                heatPump.runtimeCompressor2Heating = extractUInt16(raw, offset + 7, 0);
                heatPump.runtimeCompressor12Heating = extractUInt16(raw, offset + 8, 0);
                heatPump.runtimeCompressor1Hotwater = extractUInt16(raw, offset + 9, 0);
                heatPump.runtimeCompressor2Hotwater = extractUInt16(raw, offset + 10, 0);
                heatPump.runtimeCompressor12Hotwater = extractUInt16(raw, offset + 11, 0);
            }
        }
        if (features.featureAvailable(EnergyRuntimeHpFeatureKeys.COOLING_RUNTIME)) {
            heatPump.runtimeCompressorCooling = extractUInt16(raw, offset + 12, 0);
            if (heatPump.runtimeCompressorCooling == 32768) {
                features.setFeatureAvailable(EnergyRuntimeHpFeatureKeys.COOLING_RUNTIME, false);
            }
        }
    }
}
