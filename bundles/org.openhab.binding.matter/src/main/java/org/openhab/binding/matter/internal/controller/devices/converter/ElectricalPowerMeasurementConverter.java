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
package org.openhab.binding.matter.internal.controller.devices.converter;

import static org.openhab.binding.matter.internal.MatterBindingConstants.*;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.measure.quantity.ElectricCurrent;
import javax.measure.quantity.ElectricPotential;
import javax.measure.quantity.Power;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.ElectricalPowerMeasurementCluster;
import org.openhab.binding.matter.internal.client.dto.ws.AttributeChangedMessage;
import org.openhab.binding.matter.internal.handler.MatterBaseThingHandler;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.UnDefType;

/**
 * A converter for translating {@link ElectricalPowerMeasurementCluster} events and attributes to openHAB channels and
 * back again.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class ElectricalPowerMeasurementConverter extends GenericConverter<ElectricalPowerMeasurementCluster> {

    // IDs of the optional measurement attributes in the Electrical Power Measurement cluster, see the Matter
    // specification (global attribute AttributeList)
    private static final Long ATTRIBUTE_ID_VOLTAGE = 4L;
    private static final Long ATTRIBUTE_ID_ACTIVE_CURRENT = 5L;
    private static final Long ATTRIBUTE_ID_RMS_VOLTAGE = 11L;
    private static final Long ATTRIBUTE_ID_RMS_CURRENT = 12L;

    public ElectricalPowerMeasurementConverter(ElectricalPowerMeasurementCluster cluster,
            MatterBaseThingHandler handler, int endpointNumber, String labelPrefix) {
        super(cluster, handler, endpointNumber, labelPrefix);
    }

    @Override
    public Map<Channel, @Nullable StateDescription> createChannels(ChannelGroupUID channelGroupUID) {
        Map<Channel, @Nullable StateDescription> map = new HashMap<>();
        // Active Power is mandatory
        Channel activePowerChannel = ChannelBuilder
                .create(new ChannelUID(channelGroupUID, CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVEPOWER),
                        "Number:Power")
                .withType(CHANNEL_ELECTRICALPOWERMEASUREMENT_ACTIVEPOWER).build();
        map.put(activePowerChannel, null);

        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_ACTIVE_CURRENT)) {
            Channel activeCurrentChannel = ChannelBuilder
                    .create(new ChannelUID(channelGroupUID, CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVECURRENT),
                            "Number:ElectricCurrent")
                    .withType(CHANNEL_ELECTRICALPOWERMEASUREMENT_ACTIVECURRENT).build();
            map.put(activeCurrentChannel, null);
        }

        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_VOLTAGE)) {
            Channel voltageChannel = ChannelBuilder
                    .create(new ChannelUID(channelGroupUID, CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_VOLTAGE),
                            "Number:ElectricPotential")
                    .withType(CHANNEL_ELECTRICALPOWERMEASUREMENT_VOLTAGE).build();
            map.put(voltageChannel, null);
        }

        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_VOLTAGE)) {
            Channel rmsVoltageChannel = ChannelBuilder
                    .create(new ChannelUID(channelGroupUID, CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSVOLTAGE),
                            "Number:ElectricPotential")
                    .withType(CHANNEL_ELECTRICALPOWERMEASUREMENT_RMSVOLTAGE).build();
            map.put(rmsVoltageChannel, null);
        }

        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_CURRENT)) {
            Channel rmsCurrentChannel = ChannelBuilder
                    .create(new ChannelUID(channelGroupUID, CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSCURRENT),
                            "Number:ElectricCurrent")
                    .withType(CHANNEL_ELECTRICALPOWERMEASUREMENT_RMSCURRENT).build();
            map.put(rmsCurrentChannel, null);
        }
        return map;
    }

    @Override
    public void onEvent(AttributeChangedMessage message) {
        switch (message.path.attributeName) {
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_ACTIVE_POWER:
                updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVEPOWER,
                        message.value instanceof Number number ? activePowerToWatts(number) : UnDefType.UNDEF);
                break;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_ACTIVE_CURRENT:
                updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVECURRENT,
                        message.value instanceof Number number ? milliAmpsToAmps(number) : UnDefType.UNDEF);
                break;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_VOLTAGE:
                updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_VOLTAGE,
                        message.value instanceof Number number ? milliVoltsToVolts(number) : UnDefType.UNDEF);
                break;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_VOLTAGE:
                updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSVOLTAGE,
                        message.value instanceof Number number ? milliVoltsToVolts(number) : UnDefType.UNDEF);
                break;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_CURRENT:
                updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSCURRENT,
                        message.value instanceof Number number ? milliAmpsToAmps(number) : UnDefType.UNDEF);
                break;
        }
        super.onEvent(message);
    }

    @Override
    public void initState() {
        updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVEPOWER,
                initializingCluster.activePower != null ? activePowerToWatts(initializingCluster.activePower)
                        : UnDefType.NULL);
        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_ACTIVE_CURRENT)) {
            updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_ACTIVECURRENT,
                    initializingCluster.activeCurrent != null ? milliAmpsToAmps(initializingCluster.activeCurrent)
                            : UnDefType.UNDEF);
        }
        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_VOLTAGE)) {
            updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_VOLTAGE,
                    initializingCluster.voltage != null ? milliVoltsToVolts(initializingCluster.voltage)
                            : UnDefType.UNDEF);
        }
        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_VOLTAGE)) {
            updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSVOLTAGE,
                    initializingCluster.rmsVoltage != null ? milliVoltsToVolts(initializingCluster.rmsVoltage)
                            : UnDefType.UNDEF);
        }
        if (isSupported(ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_CURRENT)) {
            updateState(CHANNEL_ID_ELECTRICALPOWERMEASUREMENT_RMSCURRENT,
                    initializingCluster.rmsCurrent != null ? milliAmpsToAmps(initializingCluster.rmsCurrent)
                            : UnDefType.UNDEF);
        }
    }

    /**
     * The optional measurement attributes may be null while a measurement is not available, so support is taken
     * from the attribute list. Only devices that do not report one fall back to the initial value.
     */
    private boolean isSupported(String attributeName) {
        List<Long> attributeList = initializingCluster.attributeList;
        return switch (attributeName) {
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_VOLTAGE ->
                attributeList != null ? attributeList.contains(ATTRIBUTE_ID_VOLTAGE)
                        : initializingCluster.voltage != null;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_ACTIVE_CURRENT ->
                attributeList != null ? attributeList.contains(ATTRIBUTE_ID_ACTIVE_CURRENT)
                        : initializingCluster.activeCurrent != null;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_VOLTAGE ->
                attributeList != null ? attributeList.contains(ATTRIBUTE_ID_RMS_VOLTAGE)
                        : initializingCluster.rmsVoltage != null;
            case ElectricalPowerMeasurementCluster.ATTRIBUTE_RMS_CURRENT ->
                attributeList != null ? attributeList.contains(ATTRIBUTE_ID_RMS_CURRENT)
                        : initializingCluster.rmsCurrent != null;
            default -> true;
        };
    }

    private QuantityType<Power> activePowerToWatts(Number number) {
        return new QuantityType<Power>(milliToUnit(number), Units.WATT);
    }

    private QuantityType<ElectricCurrent> milliAmpsToAmps(Number number) {
        return new QuantityType<ElectricCurrent>(milliToUnit(number), Units.AMPERE);
    }

    private QuantityType<ElectricPotential> milliVoltsToVolts(Number number) {
        return new QuantityType<ElectricPotential>(milliToUnit(number), Units.VOLT);
    }

    private BigDecimal milliToUnit(Number number) {
        return new BigDecimal(number.toString()).movePointLeft(3);
    }
}
