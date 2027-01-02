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
package org.openhab.binding.net.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.net.internal.NetBindingConstants.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.net.internal.handler.DataHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Unit tests for {@link DataHandler} covering standalone mode, filtering, and typed channel updates.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class DataHandlerTest {

    @Test
    void standaloneDataHandlerUpdatesTypedChannels() {
        ThingUID thingUID = new ThingUID(THING_TYPE_DATA_HANDLER, "parser1");
        ChannelUID stringCh = new ChannelUID(thingUID, "raw");
        ChannelUID numberCh = new ChannelUID(thingUID, "temp");
        ChannelUID switchCh = new ChannelUID(thingUID, "power");
        ChannelUID contactCh = new ChannelUID(thingUID, "door");

        Channel cString = ChannelBuilder.create(stringCh, "String").build();
        Channel cNumber = ChannelBuilder.create(numberCh, "Number")
                .withConfiguration(new Configuration(Map.of("unit", "°C"))).build();
        Channel cSwitch = ChannelBuilder.create(switchCh, "Switch")
                .withConfiguration(new Configuration(Map.of("onValue", "1", "offValue", "0"))).build();
        Channel cContact = ChannelBuilder.create(contactCh, "Contact")
                .withConfiguration(new Configuration(Map.of("openValue", "OPENED", "closedValue", "CLOSED"))).build();

        Thing thing = ThingBuilder.create(THING_TYPE_DATA_HANDLER, thingUID)
                .withChannels(cString, cNumber, cSwitch, cContact).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any())).thenReturn(true);

        DataHandler handler = new DataHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback).statusUpdated(eq(thing),
                eq(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null)));

        handler.injectData("23.5");
        verify(callback).stateUpdated(eq(stringCh), eq(new StringType("23.5")));
        verify(callback).stateUpdated(eq(numberCh), eq(QuantityType.valueOf("23.5 °C")));

        handler.injectData("1");
        verify(callback).stateUpdated(eq(switchCh), eq(OnOffType.ON));

        handler.injectData("OPENED");
        verify(callback).stateUpdated(eq(contactCh), eq(OpenClosedType.OPEN));

        handler.dispose();
    }

    @Test
    void filtersFramesBySourceAndPattern() {
        ThingUID thingUID = new ThingUID(THING_TYPE_DATA_HANDLER, "filtered");
        ChannelUID numCh = new ChannelUID(thingUID, "val");
        Channel cNum = ChannelBuilder.create(numCh, "Number").build();

        Thing thing = ThingBuilder.create(THING_TYPE_DATA_HANDLER, thingUID)
                .withConfiguration(new Configuration(Map.of("sourceFilter", "192.168.1.10", "patternFilter", "\\d+")))
                .withChannels(cNum).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any())).thenReturn(true);

        DataHandler handler = new DataHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        // Wrong source IP -> ignored
        handler.processFrame(
                new ReceivedFrame("42".getBytes(StandardCharsets.UTF_8), "42", "192.168.1.99", null, PROTOCOL_UDP));
        verify(callback, never()).stateUpdated(eq(numCh), any());

        // Right source IP, wrong payload pattern -> ignored
        handler.processFrame(
                new ReceivedFrame("abc".getBytes(StandardCharsets.UTF_8), "abc", "192.168.1.10", null, PROTOCOL_UDP));
        verify(callback, never()).stateUpdated(eq(numCh), any());

        // Dots are matched literally, not as regex wildcards
        handler.processFrame(
                new ReceivedFrame("42".getBytes(StandardCharsets.UTF_8), "42", "192x168y1z10", null, PROTOCOL_UDP));
        verify(callback, never()).stateUpdated(eq(numCh), any());

        // Right source IP and matching payload -> updated
        handler.processFrame(
                new ReceivedFrame("42".getBytes(StandardCharsets.UTF_8), "42", "192.168.1.10", null, PROTOCOL_UDP));
        verify(callback).stateUpdated(eq(numCh), eq(new DecimalType("42")));

        handler.dispose();
    }

    @Test
    void supportsWildcardCommaListAndRegexSourceFilters() {
        ThingUID thingUID = new ThingUID(THING_TYPE_DATA_HANDLER, "wildcard");
        ChannelUID strCh = new ChannelUID(thingUID, "val");
        Channel cStr = ChannelBuilder.create(strCh, "String").build();

        Thing thing = ThingBuilder.create(THING_TYPE_DATA_HANDLER, thingUID)
                .withConfiguration(new Configuration(Map.of("sourceFilter", "192.168.1.*, /hook/sensor?")))
                .withChannels(cStr).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any())).thenReturn(true);

        DataHandler handler = new DataHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        handler.processFrame(
                new ReceivedFrame("a".getBytes(StandardCharsets.UTF_8), "a", "192.168.1.55", null, PROTOCOL_UDP));
        verify(callback).stateUpdated(eq(strCh), eq(new StringType("a")));

        handler.processFrame(new ReceivedFrame("b".getBytes(StandardCharsets.UTF_8), "b", "10.0.0.1", "/hook/sensor1",
                PROTOCOL_HTTP));
        verify(callback).stateUpdated(eq(strCh), eq(new StringType("b")));

        handler.processFrame(
                new ReceivedFrame("c".getBytes(StandardCharsets.UTF_8), "c", "10.0.0.1", "/hook/other", PROTOCOL_HTTP));
        verify(callback, never()).stateUpdated(eq(strCh), eq(new StringType("c")));

        handler.dispose();
    }

    @Test
    void invalidRegexFilterSetsConfigurationError() {
        ThingUID thingUID = new ThingUID(THING_TYPE_DATA_HANDLER, "badregex");
        Thing thing = ThingBuilder.create(THING_TYPE_DATA_HANDLER, thingUID)
                .withConfiguration(new Configuration(Map.of("patternFilter", "[unclosed"))).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        DataHandler handler = new DataHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        verify(callback).statusUpdated(eq(thing),
                eq(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                        "Invalid regex filter: Unclosed character class near index 8\n[unclosed\n        ^")));
        handler.dispose();
    }

    @Test
    void dropsFramesWithInvalidChecksumAndAcceptsValidOnes() {
        ThingUID thingUID = new ThingUID(THING_TYPE_DATA_HANDLER, "crc");
        ChannelUID strCh = new ChannelUID(thingUID, "raw");
        Channel cStr = ChannelBuilder.create(strCh, "String").build();

        Thing thing = ThingBuilder.create(THING_TYPE_DATA_HANDLER, thingUID)
                .withConfiguration(new Configuration(Map.of("checksumAlgorithm", "SUM-8"))).withChannels(cStr).build();

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.isChannelLinked(any())).thenReturn(true);

        DataHandler handler = new DataHandler(thing);
        handler.setCallback(callback);
        handler.initialize();

        // Invalid checksum: 0x01 + 0x02 = 0x03, but last byte is 0xFF
        handler.processFrame(
                new ReceivedFrame(new byte[] { 0x01, 0x02, (byte) 0xFF }, "0102FF", "127.0.0.1", null, PROTOCOL_UDP));
        verify(callback, never()).stateUpdated(eq(strCh), any());

        // Valid checksum: 0x01 + 0x02 = 0x03
        handler.processFrame(
                new ReceivedFrame(new byte[] { 0x01, 0x02, 0x03 }, "010203", "127.0.0.1", null, PROTOCOL_UDP));
        verify(callback).stateUpdated(eq(strCh), eq(new StringType("010203")));

        // injectHexData decodes hex to binary bytes so checksumAlgorithm works on injected frames too
        handler.injectHexData("0a 14 1e");
        verify(callback).stateUpdated(eq(strCh), eq(new StringType("0A141E")));

        handler.dispose();
    }
}
