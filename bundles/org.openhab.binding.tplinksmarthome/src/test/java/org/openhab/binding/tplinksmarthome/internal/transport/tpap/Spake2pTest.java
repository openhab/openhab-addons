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
package org.openhab.binding.tplinksmarthome.internal.transport.tpap;

import static org.junit.jupiter.api.Assertions.*;

import java.security.SecureRandom;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * Cross-implementation vectors for {@link Spake2p}, generated from the python-kasa TPAP reference with fixed
 * inputs. The SPAKE2+ scalar is drawn from a pinned {@link SecureRandom} so the exchange is reproducible.
 *
 * @author Simmon Yau - Initial contribution
 */
class Spake2pTest {

    private static final String CREDENTIALS = "61646d696e2f7365637265742d70617373636f6465"; // admin/secret-passcode
    private static final String SALT = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f";
    private static final String USER_RANDOM = "a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5";
    private static final String DEV_RANDOM = "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a";
    private static final String DEV_SHARE = "04b487d183dc4806058eb31a29bedefd7bcca987b77a381a3684871d8449c1"
            + "83942a122cc711a80453678c3032de4b6fff2c86342e82d1e7adb617c4165c43ce5e";

    private static final String EXPECTED_USER_SHARE = "04027121b257e5102954cb2e07483aeeb236e966035479a3c1f0"
            + "846735c317138d08626e4d6bc66512b207c5231c84f81d7145eba4fdbb6e96c01a8761f02001c9";
    private static final String EXPECTED_USER_CONFIRM = "22f9739e159fb02be0b749057386b565d3580cbd14eb36f6bd54595edc4629c4";
    private static final String EXPECTED_DEV_CONFIRM = "67619aee4e32aa4cd36855cf13d5904b9eefd8aeb7b78de994b4ec4cfe956cf8";
    private static final String EXPECTED_SHARED_KEY = "1b95b65b38893184eb937db062c484172b51250470b7776fe8cb4b51355b429c";

    private static final String MAC = "aabbccddeeff";

    /**
     * Pinned random that draws exactly the scalar x = 0x123456789ABCDEF: {@code new BigInteger(256, rnd)} reads one
     * 32-byte array whose big-endian value plus one is x. Fails fast if the JDK ever redraws.
     */
    private static final class FixedSecureRandom extends SecureRandom {

        private static final long serialVersionUID = 1L;

        private int calls = 0;

        @Override
        public void nextBytes(byte[] bytes) {
            calls++;
            if (calls > 100) {
                throw new IllegalStateException("nextBytes called more than once - draw loop changed");
            }
            if (bytes.length != 32) {
                throw new IllegalStateException("unexpected nextBytes length " + bytes.length);
            }
            byte[] fill = { 0x01, 0x23, 0x45, 0x67, (byte) 0x89, (byte) 0xAB, (byte) 0xCD, (byte) 0xEE };
            for (int i = 0; i < bytes.length; i++) {
                // the value goes into the least significant bytes of the array
                bytes[i] = i >= bytes.length - fill.length ? fill[i - (bytes.length - fill.length)] : 0;
            }
        }

        int calls() {
            return calls;
        }
    }

    @Test
    void spake2pShareMatchesReferenceVector() throws Exception {
        FixedSecureRandom random = new FixedSecureRandom();
        Spake2p.Spake2pResult result = Spake2p.spake2pShare(Spake2p.hexToByteArray(CREDENTIALS),
                Spake2p.hexToByteArray(SALT), 10_000, Spake2p.hexToByteArray(USER_RANDOM),
                Spake2p.hexToByteArray(DEV_RANDOM), Spake2p.hexToByteArray(DEV_SHARE), random);

        assertEquals(1, random.calls());
        assertArrayEquals(Spake2p.hexToByteArray(EXPECTED_USER_SHARE), result.userShare());
        assertArrayEquals(Spake2p.hexToByteArray(EXPECTED_USER_CONFIRM), result.userConfirm());
        assertArrayEquals(Spake2p.hexToByteArray(EXPECTED_DEV_CONFIRM), result.devConfirm());
        assertArrayEquals(Spake2p.hexToByteArray(EXPECTED_SHARED_KEY), result.sharedKey());
    }

    @Test
    void buildCredentialsWithoutExtraCrypt() throws Exception {
        assertEquals("admin/secret-passcode", Spake2p.buildCredentials(null, "admin", "secret-passcode", MAC));
        assertEquals("admin/secret-passcode",
                Spake2p.buildCredentials(new JsonObject(), "admin", "secret-passcode", MAC));
    }

    @Test
    void buildCredentialsPasswordShadow() throws Exception {
        // passwd_id 1: md5-crypt with the $1$ prefix as salt
        assertEquals("$1$saltsalt$LKkE.axk.EMQ0yl24m.KT1", Spake2p.buildCredentials(
                crypt("password_shadow", "passwd_id", 1, "passwd_prefix", "$1$saltsalt"), "", "p4ssw0rd!", MAC));
        assertEquals("$1$saltsalt$LKkE.axk.EMQ0yl24m.KT1", Spake2p.buildCredentials(
                crypt("password_shadow", "passwd_id", 1, "passwd_prefix", "$1$saltsalt"), "user1", "p4ssw0rd!", MAC));
        // passwd_id 2: plain sha1 hex
        assertEquals("1e8302268d7c07670a4c9716da22a54ebb9a361b",
                Spake2p.buildCredentials(crypt("password_shadow", "passwd_id", 2), "user1", "p4ssw0rd!", MAC));
        // passwd_id 3: sha1 of md5(username) + "_" + colon-separated uppercase MAC
        assertEquals("48d4f065e9ef54b519a44fcf7175fcfbcd336c69",
                Spake2p.buildCredentials(crypt("password_shadow", "passwd_id", 3), "myuser", "secret", MAC));
        // passwd_id 5: sha256-crypt, default and explicit rounds
        assertEquals("$5$saltsalt$f8ljr/2Juv6tdyOrkbVQEYNn2g6oCKoWl0M8SSTk5d3", Spake2p.buildCredentials(
                crypt("password_shadow", "passwd_id", 5, "passwd_prefix", "$5$saltsalt"), "user1", "p4ssw0rd!", MAC));
        assertEquals("$5$rounds=1000$saltsalt$/aLE7WoXNXAIJfL9mX7yWWczjLw7xhNsI1E6Ogca0QB",
                Spake2p.buildCredentials(
                        crypt("password_shadow", "passwd_id", 5, "passwd_prefix", "$5$rounds=1000$saltsalt"), "user1",
                        "p4ssw0rd!", MAC));
        // unknown passwd_id or a missing/empty md5-crypt prefix falls back to the passcode
        assertEquals("p4ssw0rd!",
                Spake2p.buildCredentials(crypt("password_shadow", "passwd_id", 9), "user1", "p4ssw0rd!", MAC));
        assertEquals("p4ssw0rd!", Spake2p.buildCredentials(
                crypt("password_shadow", "passwd_id", 1, "passwd_prefix", ""), "user1", "p4ssw0rd!", MAC));
    }

    @Test
    void buildCredentialsPasswordAuthkey() throws Exception {
        assertEquals("eedaggfha",
                Spake2p.buildCredentials(
                        crypt("password_authkey", "authkey_tmpkey", "tmpkey123", "authkey_dictionary", "abcdefgh"), "u",
                        "passcode", MAC));
        // the passcode is longer than the tmpkey - missing tmpkey chars are padded with 0xBB
        assertEquals("zxzzxzyx", Spake2p.buildCredentials(
                crypt("password_authkey", "authkey_tmpkey", "ab", "authkey_dictionary", "xyz"), "u", "passcode", MAC));
    }

    @Test
    void buildCredentialsPasswordShaWithSalt() throws Exception {
        // sha_name 0 hashes with the "admin" prefix, anything else with "user"
        assertEquals("946e9972da0e637efd780653bfdbcd430bfb4019cceb4078acb4882884cf7e15",
                Spake2p.buildCredentials(crypt("password_sha_with_salt", "sha_name", 0, "sha_salt", "c29tZXNhbHQ="),
                        "adminuser", "p4ssw0rd!", MAC));
        assertEquals("0b8d77f476b5b80c6f21ccbb785ccf4b717796c2b1a64af778d6ac58d919a93d",
                Spake2p.buildCredentials(crypt("password_sha_with_salt", "sha_name", 2, "sha_salt", "b3RoZXItc2FsdA=="),
                        "adminuser", "p4ssw0rd!", MAC));
    }

    @Test
    void buildCredentialsUnknownTypeOrMissingParams() throws Exception {
        assertEquals("u/p4ssw0rd!", Spake2p.buildCredentials(crypt("weird"), "u", "p4ssw0rd!", MAC));
        assertEquals("u/p4ssw0rd!", Spake2p.buildCredentials(crypt("password_shadow"), "u", "p4ssw0rd!", MAC));
    }

    @Test
    void macPassFromDeviceMacMatchesReferenceVector() throws Exception {
        assertEquals("F9F270978BAA582014CFC81E2B5966D92923B7F784DD84FD75429E38CC4EEFC9",
                Spake2p.macPassFromDeviceMac("aabbccddeeff"));
        assertEquals("8F1FA6A03EB8233E53124450445064ED9530F32D16514EC2D135D20157AB0975",
                Spake2p.macPassFromDeviceMac("00:11:22:33:44:55"));
    }

    private static JsonObject crypt(String type, Object... params) {
        JsonObject extraCrypt = new JsonObject();
        extraCrypt.addProperty("type", type);
        if (params.length > 0) {
            JsonObject paramsObject = new JsonObject();
            for (int i = 0; i < params.length; i += 2) {
                if (params[i + 1] instanceof Number number) {
                    paramsObject.addProperty((String) params[i], number);
                } else {
                    paramsObject.addProperty((String) params[i], (String) params[i + 1]);
                }
            }
            extraCrypt.add("params", paramsObject);
        }
        return extraCrypt;
    }
}
