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

import java.nio.charset.StandardCharsets;

import org.bouncycastle.crypto.generators.SCrypt;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.testing.TestVerifier;

/**
 * Tests {@link Spake2PlusProver} against a verifier implemented here from the verifier's side of the protocol.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class Spake2PlusProverTest {

    private static void assertAgreement(String code, byte[] salt) throws Exception {
        Spake2PlusProver prover = new Spake2PlusProver();
        byte[] x = prover.start(code, salt);
        TestVerifier.Answer verifier = TestVerifier.verify(code, salt, x);

        Spake2PlusProver.Result result = prover.finish(verifier.y(), verifier.confirmV());

        assertArrayEquals(verifier.expectedConfirmP(), result.confirmP());
        assertArrayEquals(verifier.verifierKey(), result.verifierKey());
        // the verifier key decrypts what the device encrypts with it
        assertEquals(code, BridgeCipher.decryptCode(BridgeCipherTest.encrypt(code, result.verifierKey(), true),
                result.verifierKey()));
    }

    @Test
    void whenSameCodeThenProverAndVerifierAgree() throws Exception {
        assertAgreement("123456", new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16 });
    }

    @Test
    void whenW0HasTopBitSetOrNotThenTranscriptStillAgrees() throws Exception {
        boolean seenHigh = false;
        boolean seenLow = false;
        byte[] salt = new byte[16];
        for (int i = 0; i < 40 && !(seenHigh && seenLow); i++) {
            String code = String.format("%06d", i);
            byte[] derived = SCrypt.generate(code.getBytes(StandardCharsets.UTF_8), salt, 16384, 8, 1, 64);
            boolean high = (derived[0] & 0x80) != 0;
            if (high && !seenHigh || !high && !seenLow) {
                assertAgreement(code, salt);
                seenHigh |= high;
                seenLow |= !high;
            }
        }
        assertTrue(seenHigh && seenLow, "codes with and without the sign byte case were checked");
    }

    @Test
    void whenWrongCodeThenConfirmationOfTheVerifierFails() throws Exception {
        byte[] salt = new byte[16];
        Spake2PlusProver prover = new Spake2PlusProver();
        byte[] x = prover.start("111111", salt);
        TestVerifier.Answer verifier = TestVerifier.verify("222222", salt, x);

        assertThrows(Spake2PlusProver.ProtocolException.class, () -> prover.finish(verifier.y(), verifier.confirmV()));
    }

    @Test
    void whenYIsNotAValidPointThenItIsRejected() {
        Spake2PlusProver prover = new Spake2PlusProver();
        prover.start("123456", new byte[16]);
        byte[] offCurve = new byte[65];
        offCurve[0] = 4;
        offCurve[64] = 1;

        assertThrows(Spake2PlusProver.ProtocolException.class, () -> prover.finish(offCurve, new byte[32]));
        assertThrows(Spake2PlusProver.ProtocolException.class, () -> prover.finish(new byte[] { 0 }, new byte[32]));
    }

    @Test
    void whenFinishWithoutStartThenIllegalState() {
        assertThrows(IllegalStateException.class, () -> new Spake2PlusProver().finish(new byte[65], new byte[32]));
    }
}
