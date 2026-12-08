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
package org.openhab.binding.icloud.internal;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.bouncycastle.crypto.CryptoException;
import org.bouncycastle.crypto.Digest;
import org.bouncycastle.crypto.agreement.srp.SRP6Util;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.util.encoders.Base64;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 *
 * SrpAuthentication implements the SRP authentication for iCloud.
 *
 * @author Simon Spielmann - Initial contribution
 * @author Simon Spielmann - Return the complete response, no iterations, hashcash header
 */
@NonNullByDefault
public class SrpAuthentication {

    private final String password;

    // N and g values from RFC 5054 - 2048 bit group
    private static final BigInteger N = new BigInteger(
            "2176617445861743577319100889180275378190766837425553851114464322"
                    + "4689886235383840957210909013086056401571399717235807266581649606"
                    + "4721484102914133641521973644771808873956554837381150726774022351"
                    + "0176252190156982074029314952962041933326626207347105454836873603"
                    + "9519702486226506248861060256971802984953561121442680157668000761"
                    + "4299882224570904138739739701719270939921147517651680636147611196"
                    + "1547623342209644278311797123637164733387141433589577347466730896"
                    + "7050807005509320424799678417036867928316761272274230314067548291"
                    + "1335824795830614395775593471019617714061736843785227034834953370"
                    + "37655006751328447510550299250924469288819");
    private static final BigInteger g = BigInteger.valueOf(2L);

    // Account name as sent to Apple
    private final String accountName;

    // SRP identity used in the client proof M1. Apple expects the trimmed account name in lower case.
    private final String I;

    /**
     * Implements SRP authentication according to Apple's specifications.
     *
     * @param accountName the account name (username)
     * @param password user password
     */
    public SrpAuthentication(String accountName, String password) {
        this.accountName = accountName.trim();
        this.I = this.accountName.toLowerCase(Locale.ROOT);
        this.password = password;
    }

    /**
     * Convert BigInteger to byte array without leading zero byte
     *
     * @param data BigInteger to convert
     * @return byte array representation of BigInteger without leading zero byte
     */
    private static byte[] toByteArray(BigInteger data) {
        byte[] signedBytes = data.toByteArray();
        if (signedBytes[0] == 0x00) {
            // Removing leading zero byte
            byte[] unsignedBytes = new byte[signedBytes.length - 1];
            System.arraycopy(signedBytes, 1, unsignedBytes, 0, unsignedBytes.length);
            return unsignedBytes;
        } else {
            return signedBytes;
        }
    }

    /**
     * Perform SRP authentication. Every call starts with a new {@code signin/init}, so a challenge is never reused.
     *
     * @param authEndpoint the authentication endpoint URL
     * @param session the session that sends the requests
     * @param trustTokens trust tokens to send with {@code signin/complete}
     * @return the response of {@code signin/complete}, whatever its status
     * @throws ICloudApiResponseException if {@code signin/init} did not answer with success
     * @throws HashcashStamp.UnsupportedChallengeException if Apple asks for more hashcash work than is supported
     */
    public SessionResponse auth(String authEndpoint, ICloudSession session, List<String> trustTokens)
            throws IOException, InterruptedException, ICloudApiResponseException, CryptoException,
            NoSuchAlgorithmException, HashcashStamp.UnsupportedChallengeException {
        Proof proof = prove(session, authEndpoint + "/signin/init", accountName, I);

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("accountName", accountName);
        requestBody.put("c", proof.c());
        requestBody.put("m1", b64Encode(proof.m1()));
        requestBody.put("m2", b64Encode(proof.m2()));
        requestBody.put("rememberMe", true);
        requestBody.put("trustTokens", trustTokens.toArray(new String[0]));

        List<Pair<String, String>> completeHeaders = new ArrayList<>();
        ICloudSession.Hashcash hashcash = session.getHashcash();
        if (hashcash != null) {
            completeHeaders.add(
                    Pair.of("X-APPLE-HC", HashcashStamp.compute(hashcash.bits(), hashcash.challenge(), Instant.now())));
        }
        return session.exchange("POST", authEndpoint + "/signin/complete?isRememberMeEnabled=true",
                JsonUtils.toJson(requestBody), completeHeaders);
    }

    /**
     * Sends the additional password proof that Apple asks for with {@code X-Apple-EDP} or {@code X-Apple-PDP} on a
     * {@code 409} of {@code signin/complete}: a second SRP exchange on {@code escrow/init} and
     * {@code escrow/complete}. Apple expects an empty account name for it, and the session key {@code k} together with
     * the proofs.
     *
     * @param authEndpoint the authentication endpoint URL
     * @param session the session of the current sign-in
     * @return the response of {@code escrow/complete}, whatever its status
     * @throws ICloudApiResponseException if {@code escrow/init} did not answer with success
     */
    public SessionResponse escrow(String authEndpoint, ICloudSession session)
            throws IOException, InterruptedException, ICloudApiResponseException, CryptoException {
        Proof proof = prove(session, authEndpoint + "/escrow/init", "", "");
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("c", proof.c());
        requestBody.put("m1", b64Encode(proof.m1()));
        requestBody.put("m2", b64Encode(proof.m2()));
        requestBody.put("k", b64Encode(proof.k()));
        return session.exchange("POST", authEndpoint + "/escrow/complete", JsonUtils.toJson(requestBody), null);
    }

    /** Client proof, expected server proof, session key and the server's {@code c} of one SRP exchange. */
    private record Proof(byte[] m1, byte[] m2, byte[] k, String c) {
    }

    /**
     * Runs the init request of an SRP exchange and computes the proofs.
     *
     * @param session the session that sends the request
     * @param initUrl URL of the init request
     * @param initAccountName account name sent in the init request
     * @param identity SRP identity used in M1
     * @return the proofs
     */
    private Proof prove(ICloudSession session, String initUrl, String initAccountName, String identity)
            throws IOException, InterruptedException, ICloudApiResponseException, CryptoException {
        SrpPassword srpPassword = new SrpPassword(password);

        byte[] clientA = new byte[256];
        new SecureRandom().nextBytes(clientA);

        BigInteger a = new BigInteger(1, clientA);
        BigInteger A = g.modPow(a, N);

        Map<String, Object> initData = Map.of("a", b64Encode(A), "accountName", initAccountName, "protocols",
                new String[] { "s2k", "s2k_fo" });

        SessionResponse initResponse = session.exchange("POST", initUrl, JsonUtils.toJson(initData), null);
        if (initResponse.statusCode() >= 300) {
            throw initResponse.toException(initUrl);
        }

        // Parse response
        JsonObject initBody = parseJson(initResponse.body());

        if (initBody == null) {
            throw new ICloudApiResponseException("Failed to parse SRP init response", 520, "");
        }

        BigInteger B = new BigInteger(1, b64Decode(initBody.get("b").getAsString()));
        byte[] s = b64Decode(initBody.get("salt").getAsString());
        String c = initBody.get("c").getAsString();
        String protocol = initBody.get("protocol").getAsString();
        // Apple sends no iteration (or 0) when the password hash itself is the key.
        JsonElement iteration = initBody.get("iteration");
        int iterations = iteration == null || iteration.isJsonNull() ? 0 : iteration.getAsInt();
        int keyLength = 32;

        srpPassword.setEncryptInfo(s, iterations, keyLength);

        // SRP-6a safety check
        if (B.mod(N).equals(BigInteger.ZERO)) {
            throw new CryptoException("Invalid server public value B");
        }

        // Calculate S
        Digest digest = new SHA256Digest();
        BigInteger x = SRP6Util.calculateX(digest, N, s, new byte[0], srpPassword.encode(protocol));
        BigInteger u = SRP6Util.calculateU(digest, N, A, B);

        BigInteger k = SRP6Util.calculateK(digest, N, g);

        BigInteger v = g.modPow(x, N);
        BigInteger S = B.subtract(k.multiply(v)).modPow(a.add(u.multiply(x)), N);

        byte[] K = sha256(toUnsigned(S, 256));

        // Compute client proof M1 = H(H(N) xor H(g) || H(I) || s || A || B || K)
        byte[] HN = sha256(toUnsigned(N, 256));
        byte[] Hg = sha256(toUnsigned(g, 256));
        byte[] Hxor = xor(HN, Hg);
        byte[] HI = sha256(identity.getBytes(StandardCharsets.UTF_8));
        byte[] M1 = sha256(concat(Hxor, HI, s, toUnsigned(A, 256), toUnsigned(B, 256), K));

        // Compute expected server proof M2 = H(A || M1 || K)
        byte[] M2 = sha256(concat(toUnsigned(A, 256), M1, K));
        return new Proof(M1, M2, K, c);
    }

    /**
     * Parse JSON response using Gson
     *
     * @param jsonString the JSON response string
     * @return the parsed JsonObject
     */
    private @Nullable JsonObject parseJson(String jsonString) {
        Gson gson = new Gson();
        return gson.fromJson(jsonString, JsonObject.class);
    }

    /**
     * Computes the SHA-256 hash of the given data.
     *
     * @param data the input data.
     * @return the SHA-256 hash as a byte array.
     * @throws NoSuchAlgorithmException if SHA-256 algorithm is not available.
     */
    static byte[] sha256(byte[] data) {
        // A digest per call: a MessageDigest is not thread safe and several accounts can sign in at the same time.
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * Converts a BigInteger to an unsigned byte array of the specified length.
     * If the byte array representation of the BigInteger is shorter than the specified length,
     * it is left-padded with zeros. If it is longer, an exception is thrown.
     *
     * @param bigInteger the BigInteger to convert.
     * @param length the desired length of the resulting byte array.
     * @return a byte array of the given length representing the unsigned BigInteger.
     */
    private static byte[] toUnsigned(BigInteger bigInteger, int length) {
        byte[] raw = bigInteger.toByteArray();
        if (raw.length == length && raw[0] != 0) {
            return raw;
        }

        byte[] unsigned;
        if (raw[0] == 0) {
            // strip leading sign byte
            unsigned = new byte[raw.length - 1];
            System.arraycopy(raw, 1, unsigned, 0, unsigned.length);
        } else {
            unsigned = raw;
        }

        if (unsigned.length == length) {
            return unsigned;
        }

        // pad to fixed length
        byte[] padded = new byte[length];
        System.arraycopy(unsigned, 0, padded, length - unsigned.length, unsigned.length);
        return padded;
    }

    /**
     * Concatenates multiple byte arrays into a single byte array.
     *
     * @param parts the byte arrays to concatenate
     * @return the concatenated byte array
     */
    private static byte[] concat(byte[]... parts) {
        int total = Arrays.stream(parts).mapToInt(p -> p.length).sum();
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    /**
     * XORs two byte arrays of the same length.
     *
     * @param a first byte array
     * @param b second byte array
     * @return the result of XORing the two byte arrays
     */
    private static byte[] xor(byte[] a, byte[] b) {
        assert (a.length == b.length);
        byte[] result = new byte[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = (byte) (a[i] ^ b[i]);
        }
        return result;
    }

    /**
     * Base64 encode
     *
     * @param data BigInteger to encode
     */
    private static String b64Encode(BigInteger data) {
        return b64Encode(toByteArray(data));
    }

    /**
     * Base64 encode
     *
     * @param data byte array to encode
     */
    private static String b64Encode(byte[] data) {
        return Base64.toBase64String(data);
    }

    /**
     * Base64 decode
     *
     * @param data string to decode
     */
    private static byte[] b64Decode(String data) {
        return Base64.decode(data);
    }
}
