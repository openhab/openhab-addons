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
package org.openhab.io.unifiedpush.internal.crypto;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EllipticCurve;
import java.security.spec.InvalidKeySpecException;
import java.util.Arrays;
import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Helpers for NIST P-256 keys in the encodings used by WebPush: public keys as uncompressed points
 * ({@code 0x04 || X || Y}, 65 bytes, RFC 8291 section 4 / RFC 8292 section 3.2) and base64url without padding.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public final class EcKeys {

    public static final int PUBLIC_KEY_LENGTH = 65;

    private static final int COORDINATE_LENGTH = 32;
    private static final byte UNCOMPRESSED_POINT = 0x04;
    private static final ECParameterSpec P256 = createP256Spec();

    private EcKeys() {
    }

    public static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /**
     * Encodes a P-256 public key as uncompressed point (65 bytes).
     */
    public static byte[] encodePublicKey(ECPublicKey publicKey) {
        ECPoint point = publicKey.getW();
        byte[] result = new byte[PUBLIC_KEY_LENGTH];
        result[0] = UNCOMPRESSED_POINT;
        writeUnsigned(point.getAffineX(), result, 1);
        writeUnsigned(point.getAffineY(), result, 1 + COORDINATE_LENGTH);
        return result;
    }

    /**
     * Decodes an uncompressed P-256 point (65 bytes) into a public key.
     *
     * @throws IllegalArgumentException if the bytes are not an uncompressed point of the expected length
     * @throws GeneralSecurityException if the point is not on the curve or the key cannot be created
     */
    public static ECPublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
        if (encoded.length != PUBLIC_KEY_LENGTH || encoded[0] != UNCOMPRESSED_POINT) {
            throw new IllegalArgumentException("Public key must be an uncompressed P-256 point of 65 bytes");
        }
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(encoded, 1, 1 + COORDINATE_LENGTH));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(encoded, 1 + COORDINATE_LENGTH, PUBLIC_KEY_LENGTH));
        // KeyFactory accepts any coordinates; refuse points off the curve already when a device registers
        if (!isOnCurve(x, y)) {
            throw new InvalidKeySpecException("Public key is not a point on the P-256 curve");
        }
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
    }

    /**
     * Creates a P-256 private key from its raw 32-byte scalar.
     */
    public static ECPrivateKey decodePrivateKey(byte[] scalar) throws GeneralSecurityException {
        return (ECPrivateKey) KeyFactory.getInstance("EC")
                .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), P256));
    }

    public static String base64Url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    /**
     * Decodes base64url, with or without padding.
     *
     * @throws IllegalArgumentException if the input is not valid base64url
     */
    public static byte[] fromBase64Url(String data) {
        return Base64.getUrlDecoder().decode(data);
    }

    private static void writeUnsigned(BigInteger value, byte[] target, int offset) {
        byte[] bytes = value.toByteArray();
        // toByteArray() is two's complement: strip a leading sign byte, left-pad short values with zeros
        int length = Math.min(bytes.length, COORDINATE_LENGTH);
        System.arraycopy(bytes, bytes.length - length, target, offset + COORDINATE_LENGTH - length, length);
    }

    private static boolean isOnCurve(BigInteger x, BigInteger y) {
        EllipticCurve curve = P256.getCurve();
        BigInteger p = ((ECFieldFp) curve.getField()).getP();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
            return false;
        }
        BigInteger left = y.multiply(y).mod(p);
        BigInteger right = x.pow(3).add(curve.getA().multiply(x)).add(curve.getB()).mod(p);
        return left.equals(right);
    }

    private static ECParameterSpec createP256Spec() {
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            // secp256r1 is a mandatory curve of every Java SE implementation
            throw new IllegalStateException("P-256 is not supported by this JVM", e);
        }
    }
}
