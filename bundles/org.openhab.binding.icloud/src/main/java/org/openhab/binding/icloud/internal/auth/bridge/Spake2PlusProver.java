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

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.ec.CustomNamedCurves;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.generators.SCrypt;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.bouncycastle.math.ec.ECPoint;
import org.bouncycastle.util.BigIntegers;
import org.bouncycastle.util.encoders.Hex;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The prover side of SPAKE2+ (P-256, SHA-256, HKDF, HMAC, scrypt) as the iCloud bridge uses it: the code the user
 * enters is the password, and the shared key decrypts the code that the device sends back.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class Spake2PlusProver {

    private static final X9ECParameters CURVE = CustomNamedCurves.getByName("secp256r1");
    private static final ECPoint POINT_M = CURVE.getCurve()
            .decodePoint(Hex.decode("02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f"));
    private static final ECPoint POINT_N = CURVE.getCurve()
            .decodePoint(Hex.decode("03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49"));
    private static final byte[] CONTEXT = "SPAKE2Web".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ID_PROVER = "com.apple.security.webprover".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ID_VERIFIER = "com.apple.security.webverifier".getBytes(StandardCharsets.US_ASCII);
    private static final int SCRYPT_N = 16384;
    private static final int SCRYPT_R = 8;
    private static final int SCRYPT_P = 1;
    private static final int SCRYPT_LENGTH = 64;
    private static final int HALF = 32;

    private final SecureRandom random;

    private @Nullable BigInteger w0;
    private @Nullable BigInteger w1;
    private @Nullable BigInteger x;
    private byte[] publicX = new byte[0];

    /** Thrown if the verifier's answer is not valid, which means the code was not the right password. */
    public static class ProtocolException extends Exception {
        private static final long serialVersionUID = 1L;

        ProtocolException(String message) {
            super(message);
        }
    }

    /**
     * The values the prover ends up with.
     *
     * @param confirmP confirmation the prover sends to the verifier
     * @param verifierKey key that decrypts the code
     */
    public record Result(byte[] confirmP, byte[] verifierKey) {
    }

    public Spake2PlusProver() {
        this(new SecureRandom());
    }

    /**
     * @param random source of the private value, tests use a fixed one
     */
    public Spake2PlusProver(SecureRandom random) {
        this.random = random;
    }

    /**
     * Derives the password values and the public value X.
     *
     * @param code the code the user entered
     * @param salt salt of the bridge push
     * @return X as uncompressed point
     */
    public byte[] start(String code, byte[] salt) {
        byte[] derived = SCrypt.generate(code.getBytes(StandardCharsets.UTF_8), salt, SCRYPT_N, SCRYPT_R, SCRYPT_P,
                SCRYPT_LENGTH);
        // The integers are not reduced: Apple's prover puts the full value into the transcript.
        BigInteger localW0 = new BigInteger(1, Arrays.copyOfRange(derived, 0, HALF));
        BigInteger localW1 = new BigInteger(1, Arrays.copyOfRange(derived, HALF, 2 * HALF));
        BigInteger order = CURVE.getN();
        BigInteger localX = BigIntegers.createRandomInRange(BigInteger.ONE, order.subtract(BigInteger.ONE), random);
        ECPoint pointX = CURVE.getG().multiply(localX).add(POINT_M.multiply(localW0.mod(order))).normalize();
        this.w0 = localW0;
        this.w1 = localW1;
        this.x = localX;
        this.publicX = pointX.getEncoded(false);
        return publicX.clone();
    }

    /**
     * Completes the exchange with the verifier's values.
     *
     * @param yBytes Y as sent by the verifier
     * @param confirmV the verifier's confirmation
     * @return the prover's confirmation and the verifier key
     * @throws ProtocolException if Y is not a valid point or the verifier's confirmation does not match
     */
    public Result finish(byte[] yBytes, byte[] confirmV) throws ProtocolException {
        BigInteger localW0 = w0;
        BigInteger localW1 = w1;
        BigInteger localX = x;
        if (localW0 == null || localW1 == null || localX == null) {
            throw new IllegalStateException("start() was not called");
        }
        try {
            BigInteger order = CURVE.getN();
            ECPoint pointY;
            try {
                pointY = CURVE.getCurve().decodePoint(yBytes).normalize();
            } catch (IllegalArgumentException e) {
                throw new ProtocolException("Y is not a point of the curve");
            }
            // The cofactor of P-256 is 1, so a valid point is in the subgroup.
            if (pointY.isInfinity() || !pointY.isValid()) {
                throw new ProtocolException("Y is not a valid point");
            }
            ECPoint t = pointY.subtract(POINT_N.multiply(localW0.mod(order))).normalize();
            ECPoint z = t.multiply(localX).normalize();
            ECPoint v = t.multiply(localW1.mod(order)).normalize();

            byte[] transcript = transcript(pointY.getEncoded(false), z.getEncoded(false), v.getEncoded(false),
                    BigIntegers.asUnsignedByteArray(localW0));
            byte[] k = MessageDigest.getInstance("SHA-256").digest(transcript);
            byte[] confirmationKeys = hkdf(k, new byte[32], "ConfirmationKeys", 64);
            byte[] kcP = Arrays.copyOfRange(confirmationKeys, 0, 32);
            byte[] kcV = Arrays.copyOfRange(confirmationKeys, 32, 64);
            byte[] sharedKey = hkdf(k, new byte[32], "SharedKey", 32);
            byte[] verifierKey = hkdf(sharedKey, new byte[32], "webVerifier", 32);

            // Apple's prover ignores a wrong confirmation and fails later; stopping here is stricter.
            if (!MessageDigest.isEqual(hmac(kcV, publicX), confirmV)) {
                throw new ProtocolException("Confirmation of the verifier does not match");
            }
            return new Result(hmac(kcP, yBytes), verifierKey);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cryptographic primitive not available", e);
        }
    }

    private byte[] transcript(byte[] y, byte[] z, byte[] v, byte[] w0Minimal) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : new byte[][] { CONTEXT, ID_PROVER, ID_VERIFIER, POINT_M.getEncoded(false),
                POINT_N.getEncoded(false), publicX, y, z, v, w0Minimal }) {
            // 64 bit little endian length, then the part
            for (int i = 0; i < 8; i++) {
                out.write(i < 4 ? (part.length >>> (8 * i)) & 0xFF : 0);
            }
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static byte[] hkdf(byte[] key, byte[] salt, String info, int length) {
        HKDFBytesGenerator generator = new HKDFBytesGenerator(new SHA256Digest());
        generator.init(new HKDFParameters(key, salt, info.getBytes(StandardCharsets.US_ASCII)));
        byte[] output = new byte[length];
        generator.generateBytes(output, 0, length);
        return output;
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }
}
