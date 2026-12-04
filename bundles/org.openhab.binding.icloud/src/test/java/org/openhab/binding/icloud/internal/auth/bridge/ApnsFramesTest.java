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

import static org.junit.jupiter.api.Assertions.*;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link ApnsFrames}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ApnsFramesTest {

    private static KeyPair keys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    @Test
    void whenNonceBuiltThenItHasTheDocumentedStructure() {
        byte[] nonce = ApnsFrames.nonce(0x0102030405060708L, new SecureRandom());

        assertEquals(17, nonce.length);
        assertEquals(0, nonce[0]);
        assertArrayEquals(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 }, Arrays.copyOfRange(nonce, 1, 9));
    }

    @Test
    void whenNonceSignedThenPrefixAndDerSignatureVerify() throws Exception {
        KeyPair pair = keys();
        byte[] nonce = ApnsFrames.nonce(System.currentTimeMillis(), new SecureRandom());

        byte[] signature = ApnsFrames.sign(pair.getPrivate(), nonce);

        assertEquals(0x01, signature[0]);
        assertEquals(0x03, signature[1]);
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(pair.getPublic());
        verifier.update(nonce);
        assertTrue(verifier.verify(Arrays.copyOfRange(signature, 2, signature.length)));
    }

    @Test
    void whenPublicKeyEncodedThenItIsAnUncompressedPoint() throws Exception {
        KeyPair pair = keys();

        byte[] encoded = ApnsFrames.encodePublicKey((ECPublicKey) pair.getPublic());

        assertEquals(65, encoded.length);
        assertEquals(4, encoded[0]);
    }

    @Test
    void whenConnectMessageBuiltThenFieldsAreInPlace() throws Exception {
        byte[] message = ApnsFrames.connectMessage(new byte[65], new byte[17], new byte[] { 1, 3, 9 });

        List<MiniProtobuf.Field> outer = MiniProtobuf.read(message);
        assertEquals(1, outer.size());
        assertEquals(1, outer.get(0).number());
        List<MiniProtobuf.Field> inner = MiniProtobuf.read(outer.get(0).bytes());
        assertEquals(List.of(1, 2, 3, 5), inner.stream().map(MiniProtobuf.Field::number).toList());
        assertEquals(86400, MiniProtobuf.read(inner.get(3).bytes()).get(0).varint());
    }

    @Test
    void whenFilterAndAckBuiltThenTopicAndIdAreEncoded() throws Exception {
        List<MiniProtobuf.Field> filter = MiniProtobuf.read(ApnsFrames.filter("com.apple.topic"));
        assertEquals(3, filter.get(0).number());
        assertEquals("com.apple.topic", MiniProtobuf.read(filter.get(0).bytes()).get(0).string());

        List<MiniProtobuf.Field> ack = MiniProtobuf.read(ApnsFrames.ack(new byte[] { 9, 8 }, 77));
        assertEquals(2, ack.get(0).number());
        List<MiniProtobuf.Field> inner = MiniProtobuf.read(ack.get(0).bytes());
        assertArrayEquals(new byte[] { 9, 8 }, inner.get(0).bytes());
        assertEquals(77, inner.get(1).varint());
    }

    @Test
    void whenServerFramesParsedThenTheyAreRecognized() {
        byte[] response = new MiniProtobuf.Writer()
                .message(1, new MiniProtobuf.Writer().string(1, "token").varint(2, 2).varint(3, 123)).toByteArray();
        byte[] push = new MiniProtobuf.Writer()
                .message(2,
                        new MiniProtobuf.Writer().bytes(1, new byte[] { 5 }).varint(2, 9).bytes(4, new byte[] { 'x' }))
                .toByteArray();

        assertEquals(new ApnsFrames.ConnectionResponse("token", 2, 123), ApnsFrames.parse(response).orElseThrow());
        ApnsFrames.Push parsed = (ApnsFrames.Push) ApnsFrames.parse(push).orElseThrow();
        assertEquals(9, parsed.id());
        assertArrayEquals(new byte[] { 'x' }, parsed.payload());
        assertEquals(new ApnsFrames.Other(), ApnsFrames
                .parse(new MiniProtobuf.Writer().message(8, new MiniProtobuf.Writer()).toByteArray()).orElseThrow());
    }

    @Test
    void whenConnectionResponseHasNoStatusThenStatusIsOk() {
        byte[] response = new MiniProtobuf.Writer()
                .message(1, new MiniProtobuf.Writer().string(1, "token").varint(3, 123)).toByteArray();

        assertEquals(new ApnsFrames.ConnectionResponse("token", ApnsFrames.STATUS_OK, 123),
                ApnsFrames.parse(response).orElseThrow());
    }

    @Test
    void whenFrameIsMalformedThenEmpty() {
        assertTrue(ApnsFrames.parse(new byte[] { 0x0A, 0x7F }).isEmpty());
    }
}
