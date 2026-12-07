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
package org.openhab.binding.tapocontrol.internal.api.protocol.tpap;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.bouncycastle.asn1.nist.NISTNamedCurves;
import org.bouncycastle.asn1.sec.SECObjectIdentifiers;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.math.ec.ECPoint;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * SPAKE2+ (suite 1) and the credential encodings of the TPAP login.
 *
 * <p>
 * The arithmetic follows the python-kasa reference implementation. The protocol points M and N are
 * distributed in compressed SEC1 form but exchanged on the wire in uncompressed X9.62 form, and the
 * transcript fields are length-prefixed with 8-byte little-endian lengths.
 *
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
final class Spake2p {

    private static final byte[] PAKE_CONTEXT_TAG = "PAKE V1".getBytes(StandardCharsets.UTF_8);
    private static final int MAX_PASSWD_ROUNDS = 100_000;
    private static final String M_HEX = "02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f";
    private static final String N_HEX = "03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49";
    private static final String CRYPT_B64_ALPHABET = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private static final ECDomainParameters DOMAIN;
    private static final ECPoint M_POINT;
    private static final ECPoint N_POINT;
    private static final BigInteger ORDER;

    static {
        /* BC 1.87 registers the curve under its NIST name only, so look it up by OID */
        X9ECParameters x9 = NISTNamedCurves.getByOID(SECObjectIdentifiers.secp256r1);
        DOMAIN = new ECDomainParameters(x9.getCurve(), x9.getG(), x9.getN(), x9.getH());
        ECPoint mPoint = DOMAIN.getCurve().decodePoint(hexToByteArray(M_HEX));
        ECPoint nPoint = DOMAIN.getCurve().decodePoint(hexToByteArray(N_HEX));
        if (mPoint == null || nPoint == null) {
            throw new ExceptionInInitializerError("Failed to decode the SPAKE2+ protocol points");
        }
        M_POINT = mPoint;
        N_POINT = nPoint;
        ORDER = DOMAIN.getN();
    }

    private Spake2p() {
    }

    /**
     * The values of the pake_share step: {@code (userShare, userConfirm, devConfirm, sharedKey)}, where
     * {@code devConfirm} is the confirmation the device has to answer with.
     */
    record Spake2pResult(byte[] userShare, byte[] userConfirm, byte[] devConfirm, byte[] sharedKey) {
    }

    static Spake2pResult spake2pShare(byte[] credentials, byte[] salt, int iterations, byte[] userRandom,
            byte[] devRandom, byte[] devShare) throws TapoErrorHandler {
        return spake2pShare(credentials, salt, iterations, userRandom, devRandom, devShare, new SecureRandom());
    }

    static Spake2pResult spake2pShare(byte[] credentials, byte[] salt, int iterations, byte[] userRandom,
            byte[] devRandom, byte[] devShare, SecureRandom random) throws TapoErrorHandler {
        try {
            BigInteger[] ab = deriveAb(credentials, salt, iterations);
            BigInteger w = ab[0].mod(ORDER);
            BigInteger h = ab[1].mod(ORDER);

            // x must be uniform in [1, order - 1]
            BigInteger bound = ORDER.subtract(BigInteger.ONE);
            BigInteger x;
            do {
                x = new BigInteger(bound.bitLength(), random);
            } while (x.compareTo(bound) >= 0);
            x = x.add(BigInteger.ONE);

            byte[] lEncoded = DOMAIN.getG().multiply(x).add(M_POINT.multiply(w)).getEncoded(false);

            ECPoint rPoint = DOMAIN.getCurve().decodePoint(devShare);
            if (rPoint == null || rPoint.isInfinity()) {
                throw new TapoErrorHandler(TapoErrorCode.ERR_DATA_FORMAT, "Invalid TPAP register response");
            }
            byte[] rEncoded = rPoint.getEncoded(false);

            ECPoint rPrime = rPoint.subtract(N_POINT.multiply(w));
            byte[] zEncoded = rPrime.multiply(x).getEncoded(false);
            byte[] vEncoded = rPrime.multiply(h).getEncoded(false);
            byte[] mEncoded = M_POINT.getEncoded(false);
            byte[] nEncoded = N_POINT.getEncoded(false);

            byte[] contextHash = sha256(concat(PAKE_CONTEXT_TAG, userRandom, devRandom));
            byte[] wEncoded = fixedLengthBigEndian(w, 32);

            // The two empty fields are part of the transcript layout
            byte[] transcript = concat(len8le(contextHash), len8le(new byte[0]), len8le(new byte[0]), len8le(mEncoded),
                    len8le(nEncoded), len8le(lEncoded), len8le(rEncoded), len8le(zEncoded), len8le(vEncoded),
                    len8le(wEncoded));
            byte[] transcriptHash = sha256(transcript);

            // Full HKDF with an explicit zero salt as long as the requested output
            byte[] confirmationKeys = hkdfSha256(transcriptHash, new byte[64],
                    "ConfirmationKeys".getBytes(StandardCharsets.UTF_8), 64);
            byte[] sharedKey = hkdfSha256(transcriptHash, new byte[32], "SharedKey".getBytes(StandardCharsets.UTF_8),
                    32);

            return new Spake2pResult(lEncoded, hmacSha256(Arrays.copyOfRange(confirmationKeys, 0, 32), rEncoded),
                    hmacSha256(Arrays.copyOfRange(confirmationKeys, 32, 64), lEncoded), sharedKey);
        } catch (GeneralSecurityException e) {
            throw new TapoErrorHandler(TapoErrorCode.ERR_DATA_FORMAT, "Invalid TPAP register response");
        }
    }

    /**
     * Return the passcode encoded as the device's {@code extra_crypt} reply asks.
     */
    static String buildCredentials(@Nullable JsonObject extraCrypt, String username, String passcode, String macNoColon)
            throws TapoErrorHandler {
        if (extraCrypt == null || extraCrypt.isEmpty()) {
            return username.isEmpty() ? passcode : username + "/" + passcode;
        }

        String cryptType = getString(extraCrypt, "type", "").toLowerCase(Locale.ROOT);
        JsonElement paramsElement = extraCrypt.get("params");
        if (paramsElement == null || !paramsElement.isJsonObject()) {
            // A type without params falls back to user/password
            return username.isEmpty() ? passcode : username + "/" + passcode;
        }
        JsonObject params = paramsElement.getAsJsonObject();

        switch (cryptType) {
            case "password_shadow": {
                Integer passwdId = getInteger(params, "passwd_id", 0);
                if (passwdId == null) {
                    return passcode;
                }
                String prefix = getString(params, "passwd_prefix", "");
                if (passwdId == 1) {
                    String encrypted = md5Crypt(passcode, prefix);
                    return encrypted != null ? encrypted : passcode;
                }
                if (passwdId == 2) {
                    return sha1Hex(passcode);
                }
                if (passwdId == 3) {
                    return sha1UsernameMacShadow(username, macNoColon, passcode);
                }
                if (passwdId == 5) {
                    String encrypted = sha256Crypt(passcode, prefix);
                    return encrypted != null ? encrypted : passcode;
                }
                return passcode;
            }
            case "password_authkey": {
                String tmpkey = getString(params, "authkey_tmpkey", "");
                String dictionary = getString(params, "authkey_dictionary", "");
                if (!tmpkey.isEmpty() && !dictionary.isEmpty()) {
                    return authkeyMask(passcode, tmpkey, dictionary);
                }
                return passcode;
            }
            case "password_sha_with_salt": {
                Integer shaName = getInteger(params, "sha_name", -1);
                if (shaName == null) {
                    return passcode;
                }
                String usernameHint = shaName == 0 ? "admin" : "user";
                String decodedSalt;
                try {
                    // The reference decoder discards non-alphabet characters, like the MIME decoder does
                    decodedSalt = new String(Base64.getMimeDecoder().decode(getString(params, "sha_salt", "")),
                            StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    return passcode;
                }
                return toHexLower(sha256((usernameHint + decodedSalt + passcode).getBytes(StandardCharsets.UTF_8)));
            }
            default:
                return username.isEmpty() ? passcode : username + "/" + passcode;
        }
    }

    /**
     * Return the default passcode, derived from the device MAC.
     */
    static String macPassFromDeviceMac(String macColon) throws TapoErrorHandler {
        byte[] macBytes;
        try {
            macBytes = hexToByteArray(macColon.replace(":", "").replace("-", ""));
        } catch (IllegalArgumentException e) {
            throw new TapoErrorHandler(TapoErrorCode.ERR_BINDING_TPAP_NOT_SUPPORTED,
                    "Invalid device MAC for TPAP default passcode derivation");
        }
        if (macBytes.length < 6) {
            throw new TapoErrorHandler(TapoErrorCode.ERR_BINDING_TPAP_NOT_SUPPORTED,
                    "Device MAC is too short for TPAP default passcode derivation");
        }

        byte[] ikm = concat("GqY5o136oa4i6VprTlMW2DpVXxmfW8".getBytes(StandardCharsets.UTF_8),
                Arrays.copyOfRange(macBytes, 3, 6), Arrays.copyOfRange(macBytes, 0, 3));
        try {
            byte[] passcode = hkdfSha256(ikm, "tp-kdf-salt-default-passcode".getBytes(StandardCharsets.UTF_8),
                    "tp-kdf-info-default-passcode".getBytes(StandardCharsets.UTF_8), 32);
            return toHexUpper(passcode);
        } catch (GeneralSecurityException e) {
            throw new TapoErrorHandler(TapoErrorCode.ERR_BINDING_TPAP_NOT_SUPPORTED,
                    "TPAP default passcode derivation failed");
        }
    }

    /**
     * HKDF with SHA-256 (RFC 5869 extract and expand).
     */
    static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int length) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);

        byte[] output = new byte[length];
        int offset = 0;
        byte[] block = new byte[0];
        for (int i = 1; offset < length; i++) {
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            if (block.length > 0) {
                mac.update(block);
            }
            mac.update(info);
            mac.update((byte) i);
            block = mac.doFinal();
            int copyLength = Math.min(32, length - offset);
            System.arraycopy(block, 0, output, offset, copyLength);
            offset += copyLength;
        }
        return output;
    }

    static String md5Hex(String value) {
        return toHexLower(md5(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static BigInteger[] deriveAb(byte[] credentials, byte[] salt, int iterations)
            throws GeneralSecurityException {
        // PBKDF2-HMAC-SHA256 over raw bytes; PBEKeySpec would re-encode the password as UTF-8 text
        byte[] derived = pbkdf2HmacSha256(credentials, salt, iterations, 80);
        return new BigInteger[] { new BigInteger(1, Arrays.copyOfRange(derived, 0, 40)),
                new BigInteger(1, Arrays.copyOfRange(derived, 40, 80)) };
    }

    private static byte[] pbkdf2HmacSha256(byte[] password, byte[] salt, int iterations, int length)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));

        byte[] output = new byte[length];
        int offset = 0;
        for (int block = 1; offset < length; block++) {
            // doFinal() resets the Mac, so it can be reused for the next F(P, S, c) iteration
            byte[] u = mac.doFinal(concat(salt, bigEndian32(block)));
            byte[] t = Arrays.copyOf(u, u.length);
            for (int i = 1; i < iterations; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) {
                    t[j] ^= u[j];
                }
            }
            int copyLength = Math.min(32, length - offset);
            System.arraycopy(t, 0, output, offset, copyLength);
            offset += copyLength;
        }
        return output;
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static @Nullable String md5Crypt(String password, String prefix) {
        if (prefix.isEmpty() || !prefix.startsWith("$1$") || password.length() > 30_000) {
            return null;
        }
        String salt = prefix.substring(3).split("\\$", 2)[0];
        if (salt.length() > 8) {
            salt = salt.substring(0, 8);
        }

        byte[] secret = password.getBytes(StandardCharsets.UTF_8);
        byte[] saltBytes = salt.getBytes(StandardCharsets.UTF_8);
        byte[] alternate = md5(concat(secret, saltBytes, secret));
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        write(data, secret);
        write(data, "$1$".getBytes(StandardCharsets.UTF_8));
        write(data, saltBytes);
        write(data, cryptRepeat(alternate, secret.length));
        int length = secret.length;
        while (length > 0) {
            data.write((length & 1) != 0 ? 0 : secret[0]);
            length >>= 1;
        }
        byte[] finalDigest = md5(data.toByteArray());

        for (int round = 0; round < 1000; round++) {
            data.reset();
            write(data, (round & 1) != 0 ? secret : finalDigest);
            if (round % 3 != 0) {
                write(data, saltBytes);
            }
            if (round % 7 != 0) {
                write(data, secret);
            }
            write(data, (round & 1) != 0 ? finalDigest : secret);
            finalDigest = md5(data.toByteArray());
        }

        int[][] order = { { 0, 6, 12 }, { 1, 7, 13 }, { 2, 8, 14 }, { 3, 9, 15 }, { 4, 10, 5 } };
        StringBuilder encoded = new StringBuilder(22);
        for (int[] triple : order) {
            encoded.append(cryptB64((finalDigest[triple[0]] & 0xFF) << 16 | (finalDigest[triple[1]] & 0xFF) << 8
                    | (finalDigest[triple[2]] & 0xFF), 4));
        }
        return "$1$" + salt + "$" + encoded + cryptB64(finalDigest[11] & 0xFF, 2);
    }

    private static @Nullable String sha256Crypt(String password, String prefix) throws TapoErrorHandler {
        if (prefix.isEmpty()) {
            return null;
        }

        int defaultRounds = 5000;
        // Only the prefix sets the rounds
        String spec = prefix.startsWith("$5$") ? prefix.substring(3) : prefix;
        Integer rounds = null;
        if (spec.startsWith("rounds=")) {
            int separator = spec.indexOf('$');
            String roundsPart = separator < 0 ? spec : spec.substring(0, separator);
            spec = separator < 0 ? "" : spec.substring(separator + 1);
            try {
                rounds = Integer.parseInt(roundsPart.substring(roundsPart.indexOf('=') + 1));
            } catch (RuntimeException e) {
                rounds = defaultRounds;
            }
        }
        String salt = spec.split("\\$", 2)[0];
        if (salt.length() > 16) {
            salt = salt.substring(0, 16);
        }

        // The rounds come from the unauthenticated pake_register reply and are hashed on the event loop
        if (rounds != null && rounds > MAX_PASSWD_ROUNDS) {
            throw new TapoErrorHandler(TapoErrorCode.ERR_DATA_FORMAT,
                    "TPAP register response has too many passwd_prefix rounds: " + rounds);
        }
        String roundsSpec = "";
        if (rounds != null) {
            rounds = Math.max(1000, rounds);
            roundsSpec = "rounds=" + rounds + "$";
        }

        byte[] secret = password.getBytes(StandardCharsets.UTF_8);
        byte[] saltBytes = salt.getBytes(StandardCharsets.UTF_8);
        byte[] alternate = sha256(concat(secret, saltBytes, secret));
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        write(data, secret);
        write(data, saltBytes);
        write(data, cryptRepeat(alternate, secret.length));
        int length = secret.length;
        while (length > 0) {
            if ((length & 1) != 0) {
                write(data, alternate);
            } else {
                write(data, secret);
            }
            length >>= 1;
        }
        byte[] finalDigest = sha256(data.toByteArray());
        byte[] pBytes = cryptRepeat(sha256(repeat(secret, secret.length)), secret.length);
        byte[] sBytes = cryptRepeat(sha256(repeat(saltBytes, 16 + (finalDigest[0] & 0xFF))), saltBytes.length);

        int effectiveRounds = rounds != null ? rounds : defaultRounds;
        for (int round = 0; round < effectiveRounds; round++) {
            data.reset();
            write(data, (round & 1) != 0 ? pBytes : finalDigest);
            if (round % 3 != 0) {
                write(data, sBytes);
            }
            if (round % 7 != 0) {
                write(data, pBytes);
            }
            write(data, (round & 1) != 0 ? finalDigest : pBytes);
            finalDigest = sha256(data.toByteArray());
        }

        int[][] order = { { 0, 10, 20 }, { 21, 1, 11 }, { 12, 22, 2 }, { 3, 13, 23 }, { 24, 4, 14 }, { 15, 25, 5 },
                { 6, 16, 26 }, { 27, 7, 17 }, { 18, 28, 8 }, { 9, 19, 29 } };
        StringBuilder encoded = new StringBuilder(43);
        for (int[] triple : order) {
            encoded.append(cryptB64((finalDigest[triple[0]] & 0xFF) << 16 | (finalDigest[triple[1]] & 0xFF) << 8
                    | (finalDigest[triple[2]] & 0xFF), 4));
        }
        return "$5$" + roundsSpec + salt + "$" + encoded
                + cryptB64((finalDigest[31] & 0xFF) << 8 | (finalDigest[30] & 0xFF), 3);
    }

    private static String authkeyMask(String passcode, String tmpkey, String dictionary) {
        int[] passcodePoints = passcode.codePoints().toArray();
        int[] tmpkeyPoints = tmpkey.codePoints().toArray();
        int[] dictionaryPoints = dictionary.codePoints().toArray();

        StringBuilder masked = new StringBuilder(Math.max(passcodePoints.length, tmpkeyPoints.length));
        for (int i = 0; i < Math.max(passcodePoints.length, tmpkeyPoints.length); i++) {
            int lhs = i < passcodePoints.length ? passcodePoints[i] : 0xBB;
            int rhs = i < tmpkeyPoints.length ? tmpkeyPoints[i] : 0xBB;
            masked.appendCodePoint(dictionaryPoints[(lhs ^ rhs) % dictionaryPoints.length]);
        }
        return masked.toString();
    }

    private static String sha1UsernameMacShadow(String username, String macNoColon, String passcode) {
        if (username.isEmpty() || !macNoColon.matches("[0-9a-fA-F]{12}")) {
            return passcode;
        }
        StringBuilder mac = new StringBuilder(17);
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                mac.append(':');
            }
            mac.append(macNoColon, i, i + 2);
        }
        return sha1Hex(md5Hex(username) + "_" + mac.toString().toUpperCase(Locale.ROOT));
    }

    private static String sha1Hex(String value) {
        return toHexLower(sha1(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static @Nullable Integer getInteger(JsonObject params, String key, int defaultValue) {
        JsonElement element = params.get(key);
        if (element == null) {
            return defaultValue;
        }
        if (element.isJsonNull() || !element.isJsonPrimitive()) {
            return null;
        }
        try {
            return element.getAsInt();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String getString(JsonObject params, String key, String defaultValue) {
        JsonElement element = params.get(key);
        if (element == null || element.isJsonNull()) {
            return defaultValue;
        }
        try {
            return element.getAsString();
        } catch (RuntimeException e) {
            return defaultValue;
        }
    }

    private static byte[] sha256(byte[] data) {
        return digest("SHA-256", data);
    }

    private static byte[] sha1(byte[] data) {
        return digest("SHA-1", data);
    }

    private static byte[] md5(byte[] data) {
        return digest("MD5", data);
    }

    private static byte[] digest(String algorithm, byte[] data) {
        try {
            return MessageDigest.getInstance(algorithm).digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toHexLower(byte[] data) {
        return toHex(data, true);
    }

    private static String toHexUpper(byte[] data) {
        return toHex(data, false);
    }

    private static String toHex(byte[] data, boolean lowerCase) {
        StringBuilder hex = new StringBuilder(data.length * 2);
        for (byte b : data) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return lowerCase ? hex.toString() : hex.toString().toUpperCase(Locale.ROOT);
    }

    static byte[] hexToByteArray(String hex) {
        if ((hex.length() & 1) != 0) {
            throw new IllegalArgumentException("Odd-length hex string");
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int high = Character.digit(hex.charAt(2 * i), 16);
            int low = Character.digit(hex.charAt(2 * i + 1), 16);
            if (high < 0 || low < 0) {
                throw new IllegalArgumentException("Non-hex character in " + hex);
            }
            out[i] = (byte) ((high << 4) | low);
        }
        return out;
    }

    static byte[] bigEndian32(int value) {
        return new byte[] { (byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value };
    }

    private static byte[] len8le(byte[] value) {
        byte[] out = new byte[8 + value.length];
        long length = value.length;
        for (int i = 0; i < 8; i++) {
            out[i] = (byte) ((length >>> (8 * i)) & 0xFF);
        }
        System.arraycopy(value, 0, out, 8, value.length);
        return out;
    }

    private static byte[] fixedLengthBigEndian(BigInteger value, int length) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[length];
        if (raw.length > length) {
            System.arraycopy(raw, raw.length - length, out, 0, length);
        } else {
            System.arraycopy(raw, 0, out, length - raw.length, raw.length);
        }
        return out;
    }

    private static byte[] cryptRepeat(byte[] data, int length) {
        if (data.length == 0) {
            return new byte[length];
        }
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) {
            out[i] = data[i % data.length];
        }
        return out;
    }

    private static byte[] repeat(byte[] data, int times) {
        byte[] out = new byte[data.length * times];
        for (int i = 0; i < times; i++) {
            System.arraycopy(data, 0, out, i * data.length, data.length);
        }
        return out;
    }

    private static String cryptB64(int value, int length) {
        StringBuilder encoded = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            encoded.append(CRYPT_B64_ALPHABET.charAt((value >> (6 * i)) & 0x3F));
        }
        return encoded.toString();
    }

    private static void write(ByteArrayOutputStream out, byte[] data) {
        out.write(data, 0, data.length);
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] out = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }
}
