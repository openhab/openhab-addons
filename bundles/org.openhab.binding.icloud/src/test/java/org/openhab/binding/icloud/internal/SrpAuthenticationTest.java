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
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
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
import org.openhab.binding.icloud.internal.utilities.Pair;

/**
 * Tests {@link SrpAuthentication} against a simulated SRP server, which computes the client proof M1 with the
 * trimmed account name in lower case, as Apple expects it, and the password key without iterations if Apple sends
 * none.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null", "unchecked" })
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

    private BigInteger serverPublicB() throws Exception {
        BigInteger k = SRP6Util.calculateK(new SHA256Digest(), N, G);
        return k.multiply(verifier()).add(G.modPow(b, N)).mod(N);
    }

    private BigInteger verifier() throws Exception {
        byte[] key;
        if (noIterations) {
            // independent of SrpPassword: the key is the plain hash of the password
            key = MessageDigest.getInstance("SHA-256").digest(PASSWORD.getBytes(StandardCharsets.UTF_8));
        } else {
            SrpPassword srpPassword = new SrpPassword(PASSWORD);
            srpPassword.setEncryptInfo(salt, ITERATIONS, 32);
            key = srpPassword.encode("s2k");
        }
        BigInteger x = SRP6Util.calculateX(new SHA256Digest(), N, salt, new byte[0], key);
        return G.modPow(x, N);
    }

    private final List<String> postedUrls = new ArrayList<>();
    private final List<List<Pair<String, String>>> completeHeaders = new ArrayList<>();
    private boolean noIterations;

    private static SessionResponse response(int status, String body) {
        return new SessionResponse(status, HttpHeaders.of(Map.of(), (a, b) -> true), body);
    }

    private Map<String, Object> authenticate(String accountName) throws Exception {
        random.nextBytes(salt);
        Map<String, Object> init = new java.util.HashMap<>(Map.of("salt", Base64.toBase64String(salt), "protocol",
                "s2k", "b", Base64.toBase64String(pad(serverPublicB())), "c", "challenge"));
        if (!noIterations) {
            init.put("iteration", ITERATIONS);
        }
        String initResponse = Objects.requireNonNull(JsonUtils.toJson(init));
        when(session.exchange(eq("POST"), eq(AUTH_ENDPOINT + "/signin/init"), anyString(), any()))
                .thenReturn(response(200, initResponse));
        when(session.exchange(eq("POST"), startsWith(AUTH_ENDPOINT + "/signin/complete"), anyString(), any()))
                .thenReturn(response(200, "{}"));

        SessionResponse result = new SrpAuthentication(accountName, PASSWORD).auth(AUTH_ENDPOINT, session,
                List.of("trust-1"));
        assertEquals(200, result.statusCode());

        ArgumentCaptor<String> urls = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<Pair<String, String>>> headers = ArgumentCaptor.forClass(List.class);
        verify(session, times(2)).exchange(eq("POST"), urls.capture(), bodies.capture(), headers.capture());
        postedUrls.addAll(urls.getAllValues());
        completeHeaders.add(headers.getAllValues().get(1));
        Map<String, Object> initBody = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(0)));
        Map<String, Object> complete = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(1)));
        assertEquals(accountName.trim(), initBody.get("accountName"));
        initA = new BigInteger(1, Base64.decode((String) initBody.get("a")));
        return complete;
    }

    @Test
    void whenIterationIsZeroThenKeyIsPasswordHashWithoutPbkdf2() throws Exception {
        noIterations = true;

        Map<String, Object> complete = authenticate("john.doe@example.com");

        assertEquals(expectedM1("john.doe@example.com"), complete.get("m1"));
        assertEquals(List.of("trust-1"), complete.get("trustTokens"));
    }

    @Test
    void whenSignInFailedThenNextAttemptStartsWithNewInit() throws Exception {
        authenticate("john.doe@example.com");
        reset(session);

        authenticate("john.doe@example.com");

        assertEquals(
                List.of(AUTH_ENDPOINT + "/signin/init", AUTH_ENDPOINT + "/signin/complete?isRememberMeEnabled=true",
                        AUTH_ENDPOINT + "/signin/init", AUTH_ENDPOINT + "/signin/complete?isRememberMeEnabled=true"),
                postedUrls);
    }

    @Test
    void whenNoHashcashChallengeThenNoStampHeader() throws Exception {
        authenticate("john.doe@example.com");

        assertTrue(completeHeaders.get(0).stream().noneMatch(h -> h.getKey().equals("X-APPLE-HC")));
    }

    @Test
    void whenHashcashChallengeThenStampHeaderIsSent() throws Exception {
        when(session.getHashcash()).thenReturn(new ICloudSession.Hashcash(8, "abc"));

        authenticate("john.doe@example.com");

        String stamp = completeHeaders.get(0).stream().filter(h -> h.getKey().equals("X-APPLE-HC")).findFirst()
                .orElseThrow().getValue();
        assertTrue(stamp.startsWith("1:8:"), stamp);
        assertTrue(stamp.contains(":abc::"), stamp);
    }

    @Test
    void whenInitFailsThenExceptionCarriesStatus() throws Exception {
        when(session.exchange(eq("POST"), eq(AUTH_ENDPOINT + "/signin/init"), anyString(), any()))
                .thenReturn(response(401, "{}"));

        ICloudApiResponseException e = assertThrows(ICloudApiResponseException.class,
                () -> new SrpAuthentication("a@b.c", PASSWORD).auth(AUTH_ENDPOINT, session, List.of()));

        assertEquals(401, e.getStatusCode());
    }

    @Test
    void whenEscrowThenProofUsesEmptyAccountNameAndSendsSessionKey() throws Exception {
        random.nextBytes(salt);
        String initResponse = Objects.requireNonNull(JsonUtils.toJson(Map.of("salt", Base64.toBase64String(salt),
                "protocol", "s2k", "b", Base64.toBase64String(pad(serverPublicB())), "c", "escrow-challenge",
                "iteration", ITERATIONS)));
        when(session.exchange(eq("POST"), eq(AUTH_ENDPOINT + "/escrow/init"), anyString(), any()))
                .thenReturn(response(200, initResponse));
        when(session.exchange(eq("POST"), eq(AUTH_ENDPOINT + "/escrow/complete"), anyString(), any()))
                .thenReturn(response(200, "{}"));

        SessionResponse result = new SrpAuthentication("John.Doe@Example.com", PASSWORD).escrow(AUTH_ENDPOINT, session);

        assertEquals(200, result.statusCode());
        ArgumentCaptor<String> bodies = ArgumentCaptor.forClass(String.class);
        verify(session, times(2)).exchange(eq("POST"), anyString(), bodies.capture(), any());
        Map<String, Object> init = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(0)));
        Map<String, Object> complete = Objects.requireNonNull(JsonUtils.toMap(bodies.getAllValues().get(1)));
        assertEquals("", init.get("accountName"));
        initA = new BigInteger(1, Base64.decode((String) init.get("a")));
        assertEquals(expectedM1(""), complete.get("m1"));
        assertEquals(Base64.toBase64String(expectedKey()), complete.get("k"));
        assertEquals(
                Base64.toBase64String(sha256(pad(initA), Base64.decode((String) complete.get("m1")), expectedKey())),
                complete.get("m2"));
        assertEquals("escrow-challenge", complete.get("c"));
        assertNull(complete.get("accountName"));
        assertNull(complete.get("trustTokens"));
    }

    private byte[] expectedKey() throws Exception {
        BigInteger u = SRP6Util.calculateU(new SHA256Digest(), N, initA, serverPublicB());
        return sha256(pad(initA.multiply(verifier().modPow(u, N)).modPow(b, N)));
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

    @Test
    void whenSeveralThreadsHashAtTheSameTimeThenEveryResultEqualsTheSingleThreadedOne() throws Exception {
        int threads = 8;
        int rounds = 2000;
        byte[][] inputs = new byte[threads][];
        byte[][] expected = new byte[threads][];
        for (int t = 0; t < threads; t++) {
            inputs[t] = ("input-" + t + "-" + "x".repeat(t * 37)).getBytes(StandardCharsets.UTF_8);
            expected[t] = sha256(inputs[t]);
        }
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            java.util.List<java.util.concurrent.Future<Boolean>> results = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int index = t;
                results.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < rounds; i++) {
                        if (!java.util.Arrays.equals(expected[index], SrpAuthentication.sha256(inputs[index]))) {
                            return false;
                        }
                    }
                    return true;
                }));
            }
            start.countDown();
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(60), () -> {
                for (java.util.concurrent.Future<Boolean> result : results) {
                    assertTrue(result.get());
                }
            });
        } finally {
            executor.shutdownNow();
        }
    }
}
