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
package org.openhab.binding.worxlandroid.internal.mqtt;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;
import org.openhab.binding.worxlandroid.internal.mqtt.MqttEnvelopeCodec.EncodedCommand;
import org.openhab.binding.worxlandroid.internal.mqtt.MqttEnvelopeCodec.ResponseMetadata;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for {@link MqttEnvelopeCodec}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class MqttEnvelopeCodecTest {

    @Test
    void buildsCustomAuthorizerUsernameWithBase64ConversionAndUrlEncoding() {
        String jwt = "a_b-c.d_e-f.g_h-i";
        String username = MqttEnvelopeCodec.buildAuthorizerUsername(jwt);

        assertEquals(
                "bot?jwt=a%2Fb%2Bc.d%2Fe%2Bf&x-amz-customauthorizer-name=''&x-amz-customauthorizer-signature=g%2Fh%2Bi",
                username);
    }

    @Test
    void rejectsMalformedJwtForAuthorizerUsername() {
        assertThrows(IllegalArgumentException.class, () -> MqttEnvelopeCodec.buildAuthorizerUsername("invalid.jwt"));
    }

    @Test
    void buildsBrandPrefixedClientId() {
        String id = MqttEnvelopeCodec.buildClientId(CloudType.KRESS, "12345");
        assertTrue(id.startsWith("KR/USER/12345/openhab/"));
    }

    @Test
    void encodesProtocol0EnvelopeInMowerTimezone() {
        Clock fixed = Clock.fixed(Instant.parse("2026-06-01T10:15:30Z"), ZoneOffset.UTC);
        MqttEnvelopeCodec codec = new MqttEnvelopeCodec(fixed);

        EncodedCommand cmd = codec.encode(0, "SN12345", "uuid-1", ZoneId.of("Europe/Helsinki"), "{\"cmd\":1}");
        assertEquals(1024, cmd.messageId());

        JsonObject json = JsonParser.parseString(cmd.payload()).getAsJsonObject();
        assertEquals(1024, json.get("id").getAsInt());
        assertEquals("SN12345", json.get("sn").getAsString());
        assertEquals("13:15:30", json.get("tm").getAsString());
        assertEquals("01/06/2026", json.get("dt").getAsString());
        assertEquals(1, json.get("cmd").getAsInt());
    }

    @Test
    void encodesProtocol1EnvelopeInUtcIso8601() {
        Clock fixed = Clock.fixed(Instant.parse("2026-06-01T10:15:30Z"), ZoneOffset.UTC);
        MqttEnvelopeCodec codec = new MqttEnvelopeCodec(fixed);

        EncodedCommand cmd = codec.encode(1, "SN12345", "uuid-vision", ZoneId.of("Europe/Helsinki"), "{\"cmd\":101}");
        assertEquals(1024, cmd.messageId());

        JsonObject json = JsonParser.parseString(cmd.payload()).getAsJsonObject();
        assertEquals(1024, json.get("id").getAsInt());
        assertEquals("uuid-vision", json.get("uuid").getAsString());
        assertEquals("2026-06-01T10:15:30Z", json.get("tm").getAsString());
        assertEquals(101, json.get("cmd").getAsInt());
        assertFalse(json.has("sn"));
        assertFalse(json.has("dt"));
    }

    @Test
    void extractsResponseMetadataFromProtocol0AndProtocol1Payloads() {
        ResponseMetadata p0 = MqttEnvelopeCodec
                .extractResponseMetadata("{\"cfg\":{\"id\":1042,\"sn\":\"SN999\"},\"dat\":{\"mac\":\"AABBCC\"}}");
        assertEquals(Set.of("SN999", "AABBCC"), p0.identifiers());
        assertEquals(Set.of(1042), p0.messageIds());

        ResponseMetadata p1 = MqttEnvelopeCodec
                .extractResponseMetadata("{\"cfg\":{\"id\":2048},\"dat\":{\"uuid\":\"uuid-42\"}}");
        assertEquals(Set.of("uuid-42"), p1.identifiers());
        assertEquals(Set.of(2048), p1.messageIds());
    }

    @Test
    void preservesGeneratedMessageIdWhenRawPayloadContainsId() {
        Clock fixed = Clock.fixed(Instant.parse("2026-06-01T10:15:30Z"), ZoneOffset.UTC);
        MqttEnvelopeCodec codec = new MqttEnvelopeCodec(fixed);

        EncodedCommand cmd = codec.encode(0, "SN12345", "uuid-1", ZoneOffset.UTC, "{\"id\":99999,\"cmd\":1}");
        assertEquals(1024, cmd.messageId());

        JsonObject json = JsonParser.parseString(cmd.payload()).getAsJsonObject();
        assertEquals(1024, json.get("id").getAsInt());
        assertEquals(1, json.get("cmd").getAsInt());
    }
}
