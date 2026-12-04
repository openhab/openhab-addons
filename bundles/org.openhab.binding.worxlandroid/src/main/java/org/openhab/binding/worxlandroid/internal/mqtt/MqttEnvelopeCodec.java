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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.cloud.CloudType;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Formats Positec MQTT command envelopes (Protocol 0 and Protocol 1), constructs AWS IoT
 * custom-authorizer MQTT usernames, and extracts correlation metadata from incoming messages.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class MqttEnvelopeCodec {
    static final int MIN_MESSAGE_ID = 1024;
    static final int MAX_MESSAGE_ID = 65535;

    private static final DateTimeFormatter P0_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter P0_DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter P1_ISO_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final AtomicInteger sequence = new AtomicInteger(MIN_MESSAGE_ID - 1);
    private final Clock clock;

    public MqttEnvelopeCodec() {
        this(Clock.systemUTC());
    }

    public MqttEnvelopeCodec(Clock clock) {
        this.clock = clock;
    }

    public record EncodedCommand(int messageId, String payload) {
    }

    public record ResponseMetadata(Set<String> identifiers, Set<Integer> messageIds) {
    }

    /**
     * Generates the next monotonic message ID in {@code [1024, 65535]}.
     */
    public int nextMessageId() {
        return sequence.updateAndGet(prev -> prev >= MAX_MESSAGE_ID ? MIN_MESSAGE_ID : prev + 1);
    }

    /**
     * Builds the AWS IoT custom-authorizer MQTT username from a Positec OAuth2 JWT access token.
     */
    public static String buildAuthorizerUsername(String jwtAccessToken) {
        String[] parts = jwtAccessToken.replace('_', '/').replace('-', '+').split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Expected 3-part JWT access token");
        }
        return "bot?jwt=" + urlEncode(parts[0]) + "." + urlEncode(parts[1]) + "&x-amz-customauthorizer-name=''"
                + "&x-amz-customauthorizer-signature=" + urlEncode(parts[2]);
    }

    /**
     * Builds the Positec MQTT client ID for the given cloud brand and user ID.
     */
    public static String buildClientId(CloudType cloudType, String userId) {
        return "%s/USER/%s/openhab/%s".formatted(cloudType.getBrandPrefix(), userId, UUID.randomUUID());
    }

    /**
     * Wraps a JSON command payload in the protocol-specific Positec MQTT envelope.
     */
    public EncodedCommand encode(int protocol, String serialNumber, String deviceUuid, ZoneId mowerZone,
            String rawPayload) {
        int id = nextMessageId();
        JsonObject envelope = new JsonObject();
        envelope.addProperty("id", id);

        if (protocol == 0) {
            ZonedDateTime now = clock.instant().atZone(mowerZone);
            envelope.addProperty("sn", serialNumber);
            envelope.addProperty("tm", P0_TIME_FORMAT.format(now));
            envelope.addProperty("dt", P0_DATE_FORMAT.format(now));
        } else {
            ZonedDateTime nowUtc = clock.instant().atZone(ZoneOffset.UTC);
            envelope.addProperty("uuid", deviceUuid);
            envelope.addProperty("tm", P1_ISO_FORMAT.format(nowUtc));
        }

        if (!rawPayload.isBlank()) {
            JsonElement parsed = JsonParser.parseString(rawPayload);
            if (parsed.isJsonObject()) {
                JsonObject payloadObj = parsed.getAsJsonObject();
                for (var entry : payloadObj.entrySet()) {
                    if (!"id".equals(entry.getKey())) {
                        envelope.add(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        return new EncodedCommand(id, envelope.toString());
    }

    /**
     * Extracts mower identifiers ({@code cfg.sn}, {@code dat.uuid}, {@code dat.mac}) and
     * message IDs ({@code id}, {@code cfg.id}, {@code dat.id}) from an incoming MQTT payload.
     */
    public static ResponseMetadata extractResponseMetadata(String jsonPayload) {
        Set<String> identifiers = new HashSet<>();
        Set<Integer> messageIds = new HashSet<>();
        try {
            JsonElement parsed = JsonParser.parseString(jsonPayload);
            if (!parsed.isJsonObject()) {
                return new ResponseMetadata(identifiers, messageIds);
            }
            JsonObject root = parsed.getAsJsonObject();
            addIntIfPresent(root, "id", messageIds);

            JsonObject cfg = getObject(root, "cfg");
            if (cfg != null) {
                addStringIfPresent(cfg, "sn", identifiers);
                addIntIfPresent(cfg, "id", messageIds);
            }

            JsonObject dat = getObject(root, "dat");
            if (dat != null) {
                addStringIfPresent(dat, "uuid", identifiers);
                addStringIfPresent(dat, "mac", identifiers);
                addIntIfPresent(dat, "id", messageIds);
            }
        } catch (JsonSyntaxException e) {
            // Ignore malformed payloads
        }
        return new ResponseMetadata(identifiers, messageIds);
    }

    private static @Nullable JsonObject getObject(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static void addStringIfPresent(JsonObject obj, String key, Set<String> target) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && !el.getAsString().isBlank()) {
            target.add(el.getAsString());
        }
    }

    private static void addIntIfPresent(JsonObject obj, String key, Set<Integer> target) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            try {
                target.add(el.getAsInt());
            } catch (NumberFormatException e) {
                // Ignore non-integer IDs
            }
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
