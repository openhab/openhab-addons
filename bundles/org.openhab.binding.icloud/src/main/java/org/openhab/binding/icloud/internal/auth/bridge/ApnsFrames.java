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
package org.openhab.binding.icloud.internal.auth.bridge;

import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.auth.bridge.MiniProtobuf.Field;

/**
 * Builds and reads the frames of the push connection: the connect message, the topic filter, the acknowledgement of a
 * push, and the frames the server sends.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class ApnsFrames {

    /** Status of the connection response. */
    public static final int STATUS_OK = 0;
    public static final int STATUS_INVALID_NONCE = 2;

    private static final int COORDINATE_LENGTH = 32;
    private static final int SIGNATURE_PREFIX_1 = 0x01;
    private static final int SIGNATURE_PREFIX_2 = 0x03;
    private static final int PUSH_TOKEN_TTL_SECONDS = 86400;

    private ApnsFrames() {
    }

    /** A frame the server sent. */
    public sealed interface ServerFrame permits ConnectionResponse, Push, Other {
    }

    /**
     * Answer to the connect message.
     *
     * @param pushToken base64 push token, if sent
     * @param status see {@code STATUS_*}
     * @param serverTimestampSeconds server time, used for a new nonce after {@link #STATUS_INVALID_NONCE}
     */
    public record ConnectionResponse(@Nullable String pushToken, int status,
            long serverTimestampSeconds) implements ServerFrame {
    }

    /**
     * A push.
     *
     * @param topic topic bytes as sent, echoed in the acknowledgement
     * @param id push ID
     * @param payload payload bytes
     */
    public record Push(byte[] topic, long id, byte[] payload) implements ServerFrame {
    }

    /** A frame the binding does not use. */
    public record Other() implements ServerFrame {
    }

    /**
     * Builds the nonce: a zero byte, the time in milliseconds as 8 bytes big endian, 8 random bytes.
     *
     * @param timestampMillis time to put into the nonce
     * @param random source of the random bytes
     * @return the 17 byte nonce
     */
    public static byte[] nonce(long timestampMillis, SecureRandom random) {
        byte[] nonce = new byte[17];
        for (int i = 0; i < 8; i++) {
            nonce[1 + i] = (byte) (timestampMillis >>> (56 - 8 * i));
        }
        byte[] randomPart = new byte[8];
        random.nextBytes(randomPart);
        System.arraycopy(randomPart, 0, nonce, 9, 8);
        return nonce;
    }

    /**
     * Signs the nonce.
     *
     * @param key the connection's private key
     * @param nonce the nonce
     * @return {@code 0x01 0x03} followed by the DER encoded ECDSA signature (SHA-256)
     * @throws GeneralSecurityException if signing failed
     */
    public static byte[] sign(PrivateKey key, byte[] nonce) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key);
        signature.update(nonce);
        byte[] der = signature.sign();
        byte[] result = new byte[der.length + 2];
        result[0] = SIGNATURE_PREFIX_1;
        result[1] = SIGNATURE_PREFIX_2;
        System.arraycopy(der, 0, result, 2, der.length);
        return result;
    }

    /**
     * @param key a P-256 public key
     * @return the 65 byte uncompressed point
     */
    public static byte[] encodePublicKey(ECPublicKey key) {
        byte[] encoded = new byte[1 + 2 * COORDINATE_LENGTH];
        encoded[0] = 0x04;
        copyCoordinate(key.getW().getAffineX(), encoded, 1);
        copyCoordinate(key.getW().getAffineY(), encoded, 1 + COORDINATE_LENGTH);
        return encoded;
    }

    private static void copyCoordinate(BigInteger value, byte[] target, int offset) {
        byte[] raw = value.toByteArray();
        int length = Math.min(raw.length, COORDINATE_LENGTH);
        System.arraycopy(raw, raw.length - length, target, offset + COORDINATE_LENGTH - length, length);
    }

    /**
     * @param publicKey the 65 byte public key
     * @param nonce the nonce
     * @param signature the signature as built by {@link #sign}
     * @return the connect message, which goes hex encoded into the URL of the connection
     */
    public static byte[] connectMessage(byte[] publicKey, byte[] nonce, byte[] signature) {
        MiniProtobuf.Writer inner = new MiniProtobuf.Writer().bytes(1, publicKey).bytes(2, nonce).bytes(3, signature)
                .message(5, new MiniProtobuf.Writer().varint(1, PUSH_TOKEN_TTL_SECONDS));
        return new MiniProtobuf.Writer().message(1, inner).toByteArray();
    }

    /**
     * @param topic APNs topic of the bridge
     * @return the frame that subscribes to the topic
     */
    public static byte[] filter(String topic) {
        return new MiniProtobuf.Writer().message(3, new MiniProtobuf.Writer().string(1, topic)).toByteArray();
    }

    /**
     * @param topic topic bytes of the push
     * @param id ID of the push
     * @return the frame that acknowledges the push
     */
    public static byte[] ack(byte[] topic, long id) {
        return new MiniProtobuf.Writer().message(2, new MiniProtobuf.Writer().bytes(1, topic).varint(2, id))
                .toByteArray();
    }

    /**
     * @param frame frame as received
     * @return the parsed frame, empty if it is malformed
     */
    public static Optional<ServerFrame> parse(byte[] frame) {
        try {
            for (Field field : MiniProtobuf.read(frame)) {
                if (field.number() == 1 && field.delimited()) {
                    return Optional.of(parseConnectionResponse(field.bytes()));
                }
                if (field.number() == 2 && field.delimited()) {
                    return Optional.of(parsePush(field.bytes()));
                }
            }
            return Optional.of(new Other());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static ServerFrame parseConnectionResponse(byte[] data) throws IOException {
        String token = null;
        // proto3 leaves out fields with the default value, so an accepted connection has no status field
        int status = STATUS_OK;
        long timestamp = 0;
        for (Field field : MiniProtobuf.read(data)) {
            switch (field.number()) {
                case 1 -> token = field.delimited() ? field.string() : null;
                case 2 -> status = (int) field.varint();
                case 3 -> timestamp = field.varint();
                default -> {
                    // not used
                }
            }
        }
        return new ConnectionResponse(token, status, timestamp);
    }

    private static ServerFrame parsePush(byte[] data) throws IOException {
        byte[] topic = new byte[0];
        long id = 0;
        byte[] payload = new byte[0];
        for (Field field : MiniProtobuf.read(data)) {
            switch (field.number()) {
                case 1 -> topic = field.bytes();
                case 2 -> id = field.varint();
                case 4 -> payload = field.bytes();
                default -> {
                    // expiration time, channel metadata and UUID are not used
                }
            }
        }
        return new Push(topic, id, payload);
    }
}
