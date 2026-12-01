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
package org.openhab.binding.icloud.internal.testing;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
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

/**
 * The verifier (device) side of the SPAKE2+ exchange, written from the verifier's formulas, to test the prover.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public final class TestVerifier {

    private TestVerifier() {
    }

    private static final X9ECParameters CURVE = CustomNamedCurves.getByName("secp256r1");
    private static final ECPoint M = CURVE.getCurve()
            .decodePoint(Hex.decode("02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f"));
    private static final ECPoint N = CURVE.getCurve()
            .decodePoint(Hex.decode("03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49"));

    /** What the verifier answers and derives. */
    public record Answer(byte[] y, byte[] confirmV, byte[] expectedConfirmP, byte[] verifierKey) {
    }

    static byte[] hkdf(byte[] key, String info, int length) {
        HKDFBytesGenerator generator = new HKDFBytesGenerator(new SHA256Digest());
        generator.init(new HKDFParameters(key, new byte[32], info.getBytes(StandardCharsets.US_ASCII)));
        byte[] out = new byte[length];
        generator.generateBytes(out, 0, length);
        return out;
    }

    static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    static void part(ByteArrayOutputStream out, byte[] data) {
        for (int i = 0; i < 8; i++) {
            out.write(i < 4 ? (data.length >>> (8 * i)) & 0xFF : 0);
        }
        out.writeBytes(data);
    }

    /** The verifier: knows L = w1*G instead of w1. */
    public static Answer verify(String code, byte[] salt, byte[] x) throws Exception {
        byte[] derived = SCrypt.generate(code.getBytes(StandardCharsets.UTF_8), salt, 16384, 8, 1, 64);
        BigInteger w0 = new BigInteger(1, Arrays.copyOfRange(derived, 0, 32));
        BigInteger w1 = new BigInteger(1, Arrays.copyOfRange(derived, 32, 64));
        BigInteger n = CURVE.getN();
        ECPoint l = CURVE.getG().multiply(w1.mod(n));
        BigInteger y = BigIntegers.createRandomInRange(BigInteger.ONE, n.subtract(BigInteger.ONE), new SecureRandom());
        ECPoint pointY = CURVE.getG().multiply(y).add(N.multiply(w0.mod(n))).normalize();
        ECPoint pointX = CURVE.getCurve().decodePoint(x);
        ECPoint z = pointX.subtract(M.multiply(w0.mod(n))).multiply(y).normalize();
        ECPoint v = l.multiply(y).normalize();
        ByteArrayOutputStream tt = new ByteArrayOutputStream();
        part(tt, "SPAKE2Web".getBytes(StandardCharsets.US_ASCII));
        part(tt, "com.apple.security.webprover".getBytes(StandardCharsets.US_ASCII));
        part(tt, "com.apple.security.webverifier".getBytes(StandardCharsets.US_ASCII));
        part(tt, M.getEncoded(false));
        part(tt, N.getEncoded(false));
        part(tt, x);
        part(tt, pointY.getEncoded(false));
        part(tt, z.getEncoded(false));
        part(tt, v.getEncoded(false));
        part(tt, BigIntegers.asUnsignedByteArray(w0));
        byte[] k = MessageDigest.getInstance("SHA-256").digest(tt.toByteArray());
        byte[] keys = hkdf(k, "ConfirmationKeys", 64);
        byte[] yBytes = pointY.getEncoded(false);
        return new Answer(yBytes, hmac(Arrays.copyOfRange(keys, 32, 64), x),
                hmac(Arrays.copyOfRange(keys, 0, 32), yBytes), hkdf(hkdf(k, "SharedKey", 32), "webVerifier", 32));
    }
}
