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

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Decrypts the code that the device sends back through the bridge.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class BridgeCipher {

    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH = 16;

    private BridgeCipher() {
    }

    /**
     * Decrypts with AES-256-GCM. Layout of the encrypted value: version (1 byte), IV (12), tag (16), cipher text. The
     * version is the additional authenticated data.
     *
     * @param encrypted the encrypted code
     * @param key the verifier key
     * @return the code, read as ISO-8859-1
     * @throws GeneralSecurityException if the value is too short or does not authenticate
     */
    public static String decryptCode(byte[] encrypted, byte[] key) throws GeneralSecurityException {
        if (encrypted.length < 1 + IV_LENGTH + TAG_LENGTH) {
            throw new GeneralSecurityException("Encrypted code is too short");
        }
        byte[] iv = Arrays.copyOfRange(encrypted, 1, 1 + IV_LENGTH);
        byte[] tag = Arrays.copyOfRange(encrypted, 1 + IV_LENGTH, 1 + IV_LENGTH + TAG_LENGTH);
        byte[] cipherText = Arrays.copyOfRange(encrypted, 1 + IV_LENGTH + TAG_LENGTH, encrypted.length);
        // The JDK expects the tag behind the cipher text.
        byte[] input = new byte[cipherText.length + TAG_LENGTH];
        System.arraycopy(cipherText, 0, input, 0, cipherText.length);
        System.arraycopy(tag, 0, input, cipherText.length, TAG_LENGTH);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_LENGTH * 8, iv));
        cipher.updateAAD(new byte[] { encrypted[0] });
        return new String(cipher.doFinal(input), StandardCharsets.ISO_8859_1);
    }
}
