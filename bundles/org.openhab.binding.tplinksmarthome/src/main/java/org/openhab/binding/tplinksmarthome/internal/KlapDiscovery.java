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
package org.openhab.binding.tplinksmarthome.internal;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.CRC32;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Discovery of Kasa devices on firmware that secures the legacy protocol. They no longer answer the port 9999
 * broadcast, but do answer TP-Link's discovery request on UDP port 20002, as the Kasa and Tapo apps send it.
 * <p>
 * The request is a 16 byte header followed by JSON with an RSA public key. The reply has the same header followed by
 * JSON with the model, the protocol ({@code IOT.*} for the Kasa JSON, {@code SMART.*} for the newer JSON that Tapo
 * devices and newer hardware revisions of some Kasa models speak) and the encryption scheme. The reply's
 * {@code device_id} is the MD5 hash of the device id
 * that {@code get_sysinfo} reports, not the id itself.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
final class KlapDiscovery {

    static final int PORT = 20002;

    private static final int HEADER_LENGTH = 16;
    private static final byte[] HEADER_START = { 0x02, 0x00, 0x00, 0x01, 0x00, 0x00, 0x11, 0x00 };
    private static final int HEADER_CHECKSUM_SEED = 0x5A6B7C8D;
    private static final int RSA_KEY_SIZE = 2048;
    private static final int QUERY_TIMEOUT_MS = 1_500;
    private static final int QUERY_ATTEMPTS = 2;
    private static final int BUFFER_SIZE = 4096;
    private static final String IOT_PREFIX = "IOT.";
    private static final String SMART_PREFIX = "SMART.";
    private static final int DEFAULT_HTTP_PORT = 80;
    private static final int DEFAULT_LOGIN_VERSION = 2;
    // The reply members that name the protocol and login, which carry no identifier of the device or its owner
    private static final List<String> LOGIN_MEMBERS = List.of("device_type", "device_model", "hw_ver",
            "mgt_encrypt_schm", "tpap");

    /**
     * The secured login a device announces in {@code mgt_encrypt_schm.encrypt_type}, or TPAP if the reply has a
     * {@code tpap} object that asks for neither TLS nor device attestation.
     */
    enum Login {
        KLAP,
        AES,
        TPAP
    }

    /**
     * A device on firmware that secures the local protocol.
     *
     * @param model model as the device reports it, such as {@code EP10(US)}
     * @param hashedDeviceId upper case MD5 hash of the device id
     * @param mac MAC address, or empty if not reported
     * @param hardwareVersion hardware version, or empty if not reported
     * @param smart whether the device speaks TP-Link's SMART JSON instead of the Kasa JSON
     * @param login the secured login the device uses
     * @param httpPort HTTP port of the secured login
     * @param loginVersion login version, which selects how AES devices expect the password
     */
    record Device(String model, String hashedDeviceId, String mac, String hardwareVersion, boolean smart, Login login,
            int httpPort, int loginVersion) {
    }

    private KlapDiscovery() {
    }

    /**
     * @return a discovery request with a new RSA public key. The devices only use the key to encrypt replies that this
     *         binding doesn't need, so the private key is discarded.
     */
    static byte[] request() throws GeneralSecurityException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(RSA_KEY_SIZE);
        final String publicKey = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(
                        generator.generateKeyPair().getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        final JsonObject params = new JsonObject();
        params.addProperty("rsa_key", publicKey);
        final JsonObject message = new JsonObject();
        message.add("params", params);
        return packet(message.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Sends the discovery request to one device and waits for its reply.
     *
     * @param host device address
     * @return the device, or empty if it doesn't answer or uses the legacy protocol
     * @throws IOException if the request can't be sent
     */
    static Optional<Device> query(final String host) throws IOException {
        final InetAddress address = InetAddress.getByName(host);
        final byte[] request;
        try {
            request = request();
        } catch (final GeneralSecurityException e) {
            throw new IOException("Failed to create the discovery request", e);
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(QUERY_TIMEOUT_MS);
            final byte[] buffer = new byte[BUFFER_SIZE];
            for (int attempt = 0; attempt < QUERY_ATTEMPTS; attempt++) {
                socket.send(new DatagramPacket(request, request.length, address, PORT));
                try {
                    while (true) {
                        final DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
                        socket.receive(reply);
                        if (address.equals(reply.getAddress())) {
                            return parse(reply.getData(), reply.getLength());
                        }
                    }
                } catch (final SocketTimeoutException e) {
                    // Send the request again, as UDP may drop it
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Header layout as the Tapo app builds it: start bytes, payload length, a random id, and a CRC32 over the whole
     * packet computed while the checksum field holds a fixed seed.
     */
    static byte[] packet(final byte[] payload) {
        final ByteBuffer buffer = ByteBuffer.allocate(HEADER_LENGTH + payload.length);
        buffer.put(HEADER_START);
        buffer.putShort(4, (short) payload.length);
        buffer.putInt(ThreadLocalRandom.current().nextInt(0x10000000));
        buffer.putInt(HEADER_CHECKSUM_SEED);
        buffer.put(payload);
        final CRC32 crc = new CRC32();
        crc.update(buffer.array());
        buffer.putInt(12, (int) crc.getValue());
        return buffer.array();
    }

    /**
     * @return the members of a discovery reply that name the protocol and login, for the log. The MAC address, the
     *         device id and the owner are left out.
     */
    static String loginMembers(final byte[] data, final int length) {
        try {
            if (JsonParser.parseString(json(data, length)) instanceof JsonObject reply
                    && reply.get("result") instanceof JsonObject result) {
                final JsonObject members = new JsonObject();
                for (final String member : LOGIN_MEMBERS) {
                    final @Nullable JsonElement value = result.get(member);
                    if (value != null) {
                        members.add(member, value);
                    }
                }
                return members.toString();
            }
            return "no result object";
        } catch (JsonParseException e) {
            return "no valid JSON";
        }
    }

    /**
     * @return the JSON of a discovery reply, without the header
     */
    private static String json(final byte[] data, final int length) {
        return length <= HEADER_LENGTH ? ""
                : new String(data, HEADER_LENGTH, length - HEADER_LENGTH, StandardCharsets.UTF_8);
    }

    /**
     * @return the device if the reply comes from a device on secured firmware: a Kasa device that speaks the Kasa JSON
     *         over KLAP, or a device that speaks the SMART JSON over KLAP, AES or TPAP. Devices that still use the
     *         legacy protocol are left out.
     */
    static Optional<Device> parse(final byte[] data, final int length) {
        if (length <= HEADER_LENGTH) {
            return Optional.empty();
        }
        try {
            final JsonElement reply = JsonParser.parseString(json(data, length));
            if (!reply.isJsonObject() || !(reply.getAsJsonObject().get("result") instanceof JsonObject result)) {
                return Optional.empty();
            }
            final String deviceType = string(result, "device_type");
            final String model = string(result, "device_model");
            final String deviceId = string(result, "device_id");
            final JsonObject scheme = result.get("mgt_encrypt_schm") instanceof JsonObject object ? object
                    : new JsonObject();
            final boolean smart = deviceType.startsWith(SMART_PREFIX);
            final Login login;
            if (smart && result.get("tpap") instanceof JsonObject tpap && tpapLevel(tpap, "tls") == 0
                    && tpapLevel(tpap, "dac") != 1) {
                // Devices that moved to TPAP may still announce AES in encrypt_type, and reject an AES handshake.
                // The TPAP login supports neither TLS nor device attestation, so a device that asks for one keeps the
                // login of encrypt_type.
                login = Login.TPAP;
            } else {
                try {
                    login = Login.valueOf(string(scheme, "encrypt_type").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    return Optional.empty();
                }
            }
            if (!(smart || (deviceType.startsWith(IOT_PREFIX) && login == Login.KLAP)) || model.isEmpty()
                    || deviceId.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new Device(model, deviceId.toUpperCase(Locale.ROOT), string(result, "mac"),
                    string(result, "hw_ver"), smart, login, integer(scheme, "http_port", DEFAULT_HTTP_PORT),
                    integer(scheme, "lv", DEFAULT_LOGIN_VERSION)));
        } catch (JsonParseException e) {
            return Optional.empty();
        }
    }

    /**
     * @param deviceId device id as {@code get_sysinfo} reports it
     * @return the upper case hash that the discovery reply carries for this device
     */
    static String hashDeviceId(final String deviceId) {
        try {
            return HexFormat.of().withUpperCase()
                    .formatHex(MessageDigest.getInstance("MD5").digest(deviceId.getBytes(StandardCharsets.UTF_8)));
        } catch (final GeneralSecurityException e) {
            // Every Java runtime has to provide MD5
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return the member as the TPAP login reads it: {@code true} is 1, and a missing or malformed value is 0
     */
    private static int tpapLevel(final JsonObject tpap, final String member) {
        if (!(tpap.get(member) instanceof JsonPrimitive value)) {
            return 0;
        }
        try {
            return value.isBoolean() ? (value.getAsBoolean() ? 1 : 0) : value.getAsInt();
        } catch (final NumberFormatException e) {
            return 0;
        }
    }

    private static int integer(final JsonObject object, final String member, final int defaultValue) {
        final @Nullable JsonElement value = object.get(member);
        try {
            return value != null && value.isJsonPrimitive() ? value.getAsInt() : defaultValue;
        } catch (final NumberFormatException e) {
            return defaultValue;
        }
    }

    private static String string(final JsonObject object, final String member) {
        final @Nullable JsonElement value = object.get(member);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
