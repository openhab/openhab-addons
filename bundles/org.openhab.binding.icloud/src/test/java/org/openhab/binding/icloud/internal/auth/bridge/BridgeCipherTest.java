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
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link BridgeCipher}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class BridgeCipherTest {

    private static final byte[] KEY = new byte[32];

    /** Encrypts as the device does: version, IV, tag, cipher text. */
    static byte[] encrypt(String code, byte[] key, boolean tagFirst) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(new byte[] { 0 });
        byte[] output = cipher.doFinal(code.getBytes(StandardCharsets.ISO_8859_1));
        byte[] cipherText = java.util.Arrays.copyOfRange(output, 0, output.length - 16);
        byte[] tag = java.util.Arrays.copyOfRange(output, output.length - 16, output.length);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(0);
        out.writeBytes(iv);
        if (tagFirst) {
            out.writeBytes(tag);
            out.writeBytes(cipherText);
        } else {
            out.writeBytes(cipherText);
            out.writeBytes(tag);
        }
        return out.toByteArray();
    }

    @Test
    void whenEncryptedWithTagBeforeCipherTextThenCodeIsDecrypted() throws Exception {
        assertEquals("123456", BridgeCipher.decryptCode(encrypt("123456", KEY, true), KEY));
    }

    @Test
    void whenTagIsAfterTheCipherTextThenDecryptionFails() throws Exception {
        byte[] wrongOrder = encrypt("123456", KEY, false);

        assertThrows(GeneralSecurityException.class, () -> BridgeCipher.decryptCode(wrongOrder, KEY));
    }

    @Test
    void whenWrongKeyOrTooShortThenDecryptionFails() throws Exception {
        byte[] encrypted = encrypt("123456", KEY, true);
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;

        assertThrows(GeneralSecurityException.class, () -> BridgeCipher.decryptCode(encrypted, otherKey));
        assertThrows(GeneralSecurityException.class, () -> BridgeCipher.decryptCode(new byte[10], KEY));
    }
}
