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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.ElectricalPowerMeasurementCluster;
import org.openhab.binding.matter.internal.client.dto.ws.AttributeChangedMessage;
import org.openhab.binding.matter.internal.client.dto.ws.Path;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.UnDefType;

/**
 * Test class for ElectricalPowerMeasurementConverter
 * 
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
class ElectricalPowerMeasurementConverterTest extends BaseMatterConverterTest {

    @Mock
    @NonNullByDefault({})
    private ElectricalPowerMeasurementCluster mockCluster;
    @NonNullByDefault({})
    private ElectricalPowerMeasurementConverter converter;

    @Override
    @BeforeEach
    void setUp() {
        super.setUp();
        mockCluster.activeCurrent = BigInteger.valueOf(1000); // 1A
        mockCluster.voltage = BigInteger.valueOf(230000); // 230V
        mockCluster.rmsVoltage = BigInteger.valueOf(230900); // 230.9V
        mockCluster.rmsCurrent = BigInteger.valueOf(1500); // 1.5A
        converter = new ElectricalPowerMeasurementConverter(mockCluster, mockHandler, 1, "TestLabel");
    }

    @Test
    void testCreateChannels() {
        ChannelGroupUID channelGroupUID = new ChannelGroupUID("matter:node:test:12345:1");
        Map<Channel, @Nullable StateDescription> channels = converter.createChannels(channelGroupUID);
        assertEquals(5, channels.size());

        for (Channel channel : channels.keySet()) {
            String channelId = channel.getUID().getIdWithoutGroup();
            switch (channelId) {
                case "electricalpowermeasurement-activepower":
                    assertEquals("Number:Power", channel.getAcceptedItemType());
                    break;
                case "electricalpowermeasurement-activecurrent":
                    assertEquals("Number:ElectricCurrent", channel.getAcceptedItemType());
                    break;
                case "electricalpowermeasurement-voltage":
                    assertEquals("Number:ElectricPotential", channel.getAcceptedItemType());
                    break;
                case "electricalpowermeasurement-rmsvoltage":
                    assertEquals("Number:ElectricPotential", channel.getAcceptedItemType());
                    break;
                case "electricalpowermeasurement-rmscurrent":
                    assertEquals("Number:ElectricCurrent", channel.getAcceptedItemType());
                    break;
            }
        }
    }

    @Test
    void testCreateChannelsWithAttributeListAndNullValues() {
        // the attribute list reports the optional attributes, but no measurement is available yet
        mockCluster.activeCurrent = null;
        mockCluster.voltage = null;
        mockCluster.rmsVoltage = null;
        mockCluster.rmsCurrent = null;
        mockCluster.attributeList = List.of(4L, 5L, 11L, 12L);
        ChannelGroupUID channelGroupUID = new ChannelGroupUID("matter:node:test:12345:1");
        Map<Channel, @Nullable StateDescription> channels = converter.createChannels(channelGroupUID);
        assertEquals(5, channels.size());
    }

    @Test
    void testCreateChannelsWithAttributeListOmittingAttribute() {
        // the attribute list is authoritative: rmsVoltage (11) is omitted even though a value is reported
        mockCluster.attributeList = List.of(4L, 5L, 12L);
        ChannelGroupUID channelGroupUID = new ChannelGroupUID("matter:node:test:12345:1");
        Map<Channel, @Nullable StateDescription> channels = converter.createChannels(channelGroupUID);
        assertEquals(4, channels.size());
        assertTrue(channels.keySet().stream().noneMatch(
                channel -> "electricalpowermeasurement-rmsvoltage".equals(channel.getUID().getIdWithoutGroup())));
    }

    @Test
    void testOnEventWithActivePower() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "activePower";
        message.value = 230000; // 230W
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(230.0, Units.WATT)));
    }

    @Test
    void testOnEventWithActiveCurrent() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "activeCurrent";
        message.value = 1000; // 1A
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activecurrent"),
                eq(new QuantityType<>(1.0, Units.AMPERE)));
    }

    @Test
    void testOnEventWithVoltage() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "voltage";
        message.value = 230000; // 230V
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-voltage"),
                eq(new QuantityType<>(230.0, Units.VOLT)));
    }

    @Test
    void testOnEventWithRmsVoltage() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "rmsVoltage";
        message.value = BigInteger.valueOf(230900); // 230.9V
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmsvoltage"),
                eq(new QuantityType<>(new BigDecimal("230.9"), Units.VOLT)));
    }

    @Test
    void testOnEventWithRmsCurrent() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "rmsCurrent";
        message.value = BigInteger.valueOf(1500); // 1.5A
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmscurrent"),
                eq(new QuantityType<>(new BigDecimal("1.5"), Units.AMPERE)));
    }

    @Test
    void testOnEventKeepsDecimals() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();

        message.path.attributeName = "voltage";
        message.value = BigInteger.valueOf(233900);
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-voltage"),
                eq(new QuantityType<>(new BigDecimal("233.9"), Units.VOLT)));

        message.path.attributeName = "activeCurrent";
        message.value = BigInteger.valueOf(2600);
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activecurrent"),
                eq(new QuantityType<>(new BigDecimal("2.6"), Units.AMPERE)));

        message.path.attributeName = "activePower";
        message.value = BigInteger.valueOf(751123);
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(new BigDecimal("751.123"), Units.WATT)));
    }

    @Test
    void testOnEventWithNegativeAndLargePower() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "activePower";

        message.value = BigInteger.valueOf(-1500);
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(new BigDecimal("-1.5"), Units.WATT)));

        // larger than Integer.MAX_VALUE mW
        message.value = BigInteger.valueOf(3_000_000_500L);
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(new BigDecimal("3000000.5"), Units.WATT)));
    }

    @Test
    void testOnEventWithInvalidValue() {
        AttributeChangedMessage message = new AttributeChangedMessage();
        message.path = new Path();
        message.path.attributeName = "activePower";
        message.value = "invalid";
        converter.onEvent(message);
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(UnDefType.UNDEF));
    }

    @Test
    void testInitState() {
        mockCluster.activePower = BigInteger.valueOf(230000); // 230W
        mockCluster.activeCurrent = BigInteger.valueOf(1000); // 1A
        mockCluster.voltage = BigInteger.valueOf(230000); // 230V
        mockCluster.rmsVoltage = BigInteger.valueOf(230900); // 230.9V
        mockCluster.rmsCurrent = BigInteger.valueOf(1500); // 1.5A
        converter.initState();

        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(230.0, Units.WATT)));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activecurrent"),
                eq(new QuantityType<>(1.0, Units.AMPERE)));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-voltage"),
                eq(new QuantityType<>(230.0, Units.VOLT)));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmsvoltage"),
                eq(new QuantityType<>(new BigDecimal("230.9"), Units.VOLT)));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmscurrent"),
                eq(new QuantityType<>(new BigDecimal("1.5"), Units.AMPERE)));
    }

    @Test
    void testInitStateSeedsUndefForSupportedAttributesWithoutValues() {
        mockCluster.activePower = BigInteger.valueOf(230000); // 230W
        mockCluster.activeCurrent = null;
        mockCluster.voltage = null;
        mockCluster.rmsVoltage = null;
        mockCluster.rmsCurrent = null;
        mockCluster.attributeList = List.of(4L, 5L, 11L, 12L);
        converter.initState();

        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(new QuantityType<>(230.0, Units.WATT)));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activecurrent"),
                eq(UnDefType.UNDEF));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-voltage"), eq(UnDefType.UNDEF));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmsvoltage"),
                eq(UnDefType.UNDEF));
        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-rmscurrent"),
                eq(UnDefType.UNDEF));
    }

    @Test
    void testInitStateWithNullValues() {
        mockCluster.activePower = null;
        mockCluster.activeCurrent = null;
        mockCluster.voltage = null;
        mockCluster.rmsVoltage = null;
        mockCluster.rmsCurrent = null;
        converter.initState();

        verify(mockHandler, times(1)).updateState(eq(1), eq("electricalpowermeasurement-activepower"),
                eq(UnDefType.NULL));
    }
}
