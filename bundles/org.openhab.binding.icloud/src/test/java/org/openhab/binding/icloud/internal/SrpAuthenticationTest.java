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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups;
import org.bouncycastle.crypto.agreement.srp.SRP6Util;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.util.encoders.Base64;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Tests {@link SrpAuthentication} against a simulated SRP server, which computes the client proof M1 with the
 * trimmed account name in lower case, as Apple expects it.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class SrpAuthenticationTest {

    private static final String AUTH_ENDPOINT = "https://idmsa.apple.com/appleauth/auth";
    private static final String PASSWORD = "secret password";
    private static final int ITERATIONS = 1000;

    private static final BigInteger N = SRP6StandardGroups.rfc5054_2048.getN();
    private static final BigInteger G = SRP6StandardGroups.rfc5054_2048.getG();

    private final SecureRandom random = new SecureRandom();
    private final byte[] salt = new byte[16];
    private final BigInteger b = new BigInteger(256, random);
    private final ICloudSession session = mock(ICloudSession.class);
    private BigInteger initA = BigInteger.ZERO;

    @Test
    void accountNameIsTrimmedAndIdentityIsLowerCase() throws Exception {
        Map<String, Object> complete = authenticate(" John.Doe@Example.com ");

        assertEquals("John.Doe@Example.com", complete.get("accountName"));
        assertEquals(expectedM1("john.doe@example.com"), complete.get("m1"));
    }

    @Test
    void lowerCaseAccountNameIsUnchanged() throws Exception {
        Map<String, Object> complete = authenticate("john.doe@example.com");

        assertEquals("john.doe@example.com", complete.get("accountName"));
        assertEquals(expectedM1("john.doe@example.com"), complete.get("m1"));
    }

    private BigInteger serverPublicB() {
        BigInteger k = SRP6Util.calculateK(new SHA256Digest(), N, G);
        return k.multiply(verifier()).add(G.modPow(b, N)).mod(N);
    }

    private BigInteger verifier() {
        SrpPassword srpPassword = new SrpPassword(PASSWORD);
        srpPassword.setEncryptInfo(salt, ITERATIONS, 32);
        BigInteger x = SRP6Util.calculateX(new SHA256Digest(), N, salt, new byte[0], srpPassword.encode("s2k"));
        return G.modPow(x, N);
    }

    private Map<String, Object> authenticate(String accountName) throws Exception {
        random.nextBytes(salt);
        String initResponse = Objects
                .requireNonNull(JsonUtils.toJson(Map.of("iteration", ITERATIONS, "salt", Base64.toBase64String(salt),
                        "protocol", "s2k", "b", Base64.toBase64String(pad(serverPublicB())), "c", "challenge")));
        when(session.post(eq(AUTH_ENDPOINT + "/signin/init"), anyString(), any())).thenReturn(initResponse);
        when(session.post(startsWith(AUTH_ENDPOINT + "/signin/complete"), anyString(), any())).thenReturn("{}");

        new SrpAuthentication(accountName, PASSWORD, List.of()).auth(AUTH_ENDPOINT, session);

        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(session, times(2)).post(anyString(), bodies.capture(), any());
        Map<String, Object> init = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(0)));
        Map<String, Object> complete = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(1)));
        assertEquals(accountName.trim(), init.get("accountName"));
        initA = new BigInteger(1, Base64.decode((String) init.get("a")));
        return complete;
    }

    private String expectedM1(String identity) throws Exception {
        BigInteger serverB = serverPublicB();
        BigInteger u = SRP6Util.calculateU(new SHA256Digest(), N, initA, serverB);
        BigInteger s = initA.multiply(verifier().modPow(u, N)).modPow(b, N);
        byte[] key = sha256(pad(s));
        byte[] hN = sha256(pad(N));
        byte[] hG = sha256(pad(G));
        byte[] xor = new byte[hN.length];
        for (int i = 0; i < xor.length; i++) {
            xor[i] = (byte) (hN[i] ^ hG[i]);
        }
        return Base64.toBase64String(
                sha256(xor, sha256(identity.getBytes(StandardCharsets.UTF_8)), salt, pad(initA), pad(serverB), key));
    }

    private static byte[] pad(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] padded = new byte[256];
        int length = Math.min(raw.length, 256);
        System.arraycopy(raw, raw.length - length, padded, 256 - length, length);
        return padded;
    }

    private static byte[] sha256(byte[]... parts) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (byte[] part : parts) {
            digest.update(part);
        }
        return digest.digest();
    }
}
