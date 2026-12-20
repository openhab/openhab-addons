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
package org.openhab.io.unifiedpush.internal.crypto;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.io.unifiedpush.internal.crypto.EcKeys.base64Url;
import static org.openhab.io.unifiedpush.internal.crypto.EcKeys.fromBase64Url;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.io.unifiedpush.internal.crypto.WebPushEncryptor.ContentKeys;

/**
 * Tests for {@link WebPushEncryptor}, using the test vector of RFC 8291 Appendix A.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class WebPushEncryptorTest {

    // RFC 8291 Appendix A
    private static final String PLAINTEXT = "When I grow up, I want to be a watermelon";
    private static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    private static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    private static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
    private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    private static final String AUTH_SECRET = "BTBZMqHH6r4Tts7J_aSIgg";
    private static final String ECDH_SECRET = "kyrL1jIIOHEzg3sM2ZWRHDRB62YACZhhSlknJ672kSs";
    private static final String CEK = "oIhVW04MRdy2XN9CiKLxTg";
    private static final String NONCE = "4h_95klXJ5E_qnoN";
    private static final String CIPHERTEXT = "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ";

    private final WebPushEncryptor encryptor = new WebPushEncryptor();

    @Test
    void rfc8291KeyDerivation() throws GeneralSecurityException {
        KeyAgreement keyAgreement = KeyAgreement.getInstance("ECDH");
        keyAgreement.init(EcKeys.decodePrivateKey(fromBase64Url(AS_PRIVATE)));
        keyAgreement.doPhase(EcKeys.decodePublicKey(fromBase64Url(UA_PUBLIC)), true);
        byte[] ecdhSecret = keyAgreement.generateSecret();
        assertEquals(ECDH_SECRET, base64Url(ecdhSecret));

        ContentKeys keys = WebPushEncryptor.deriveContentKeys(ecdhSecret, fromBase64Url(AUTH_SECRET),
                fromBase64Url(UA_PUBLIC), fromBase64Url(AS_PUBLIC), fromBase64Url(SALT));
        assertEquals(CEK, base64Url(keys.cek()));
        assertEquals(NONCE, base64Url(keys.nonce()));
    }

    @Test
    void rfc8291EncryptedMessage() throws GeneralSecurityException {
        KeyPair asKeyPair = new KeyPair(EcKeys.decodePublicKey(fromBase64Url(AS_PUBLIC)),
                EcKeys.decodePrivateKey(fromBase64Url(AS_PRIVATE)));

        byte[] body = encryptor.encrypt(PLAINTEXT.getBytes(StandardCharsets.UTF_8), fromBase64Url(UA_PUBLIC),
                fromBase64Url(AUTH_SECRET), asKeyPair, fromBase64Url(SALT));

        // header: salt || rs (uint32, 4096) || idlen (65) || keyid (as_public), followed by the ciphertext
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        expected.writeBytes(fromBase64Url(SALT));
        expected.writeBytes(new byte[] { 0x00, 0x00, 0x10, 0x00, 0x41 });
        expected.writeBytes(fromBase64Url(AS_PUBLIC));
        expected.writeBytes(fromBase64Url(CIPHERTEXT));
        assertEquals(base64Url(expected.toByteArray()), base64Url(body));
        assertTrue(base64Url(body).startsWith("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z"));
    }

    @Test
    void encryptedMessageCanBeDecryptedByTheUserAgent() throws GeneralSecurityException {
        KeyPair uaKeyPair = EcKeys.generateKeyPair();
        byte[] uaPublic = EcKeys.encodePublicKey((ECPublicKey) uaKeyPair.getPublic());
        byte[] authSecret = fromBase64Url(AUTH_SECRET);
        byte[] plaintext = "{\"message\":\"Garage door open – Tür offen\"}".getBytes(StandardCharsets.UTF_8);

        byte[] first = encryptor.encrypt(plaintext, uaPublic, authSecret);
        byte[] second = encryptor.encrypt(plaintext, uaPublic, authSecret);

        assertArrayEquals(plaintext, decrypt(first, uaKeyPair.getPrivate(), uaPublic, authSecret));
        assertArrayEquals(plaintext, decrypt(second, uaKeyPair.getPrivate(), uaPublic, authSecret));
        assertFalse(Arrays.equals(first, second), "salt and ephemeral key must differ per message");
    }

    @Test
    void largestPlaintextFillsExactlyOneRecord() throws GeneralSecurityException {
        byte[] uaPublic = EcKeys.encodePublicKey((ECPublicKey) EcKeys.generateKeyPair().getPublic());
        byte[] authSecret = fromBase64Url(AUTH_SECRET);

        byte[] body = encryptor.encrypt(new byte[WebPushEncryptor.MAX_PLAINTEXT_LENGTH], uaPublic, authSecret);
        assertEquals(WebPushEncryptor.RECORD_SIZE, body.length);

        assertThrows(IllegalArgumentException.class,
                () -> encryptor.encrypt(new byte[WebPushEncryptor.MAX_PLAINTEXT_LENGTH + 1], uaPublic, authSecret));
    }

    @Test
    void malformedSubscriptionKeysAreRejected() throws GeneralSecurityException {
        byte[] plaintext = PLAINTEXT.getBytes(StandardCharsets.UTF_8);
        byte[] uaPublic = fromBase64Url(UA_PUBLIC);
        byte[] authSecret = fromBase64Url(AUTH_SECRET);

        assertThrows(IllegalArgumentException.class,
                () -> encryptor.encrypt(plaintext, Arrays.copyOf(uaPublic, 64), authSecret));
        assertThrows(IllegalArgumentException.class,
                () -> encryptor.encrypt(plaintext, uaPublic, Arrays.copyOf(authSecret, 15)));

        byte[] notOnCurve = uaPublic.clone();
        notOnCurve[64] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> encryptor.encrypt(plaintext, notOnCurve, authSecret));
    }

    /**
     * Receiver side of RFC 8291, as implemented by the user agent.
     */
    private static byte[] decrypt(byte[] body, PrivateKey uaPrivate, byte[] uaPublic, byte[] authSecret)
            throws GeneralSecurityException {
        ByteBuffer buffer = ByteBuffer.wrap(body);
        byte[] salt = new byte[16];
        buffer.get(salt);
        assertEquals(WebPushEncryptor.RECORD_SIZE, buffer.getInt());
        byte[] asPublic = new byte[buffer.get()];
        buffer.get(asPublic);
        byte[] ciphertext = new byte[buffer.remaining()];
        buffer.get(ciphertext);

        KeyAgreement keyAgreement = KeyAgreement.getInstance("ECDH");
        keyAgreement.init(uaPrivate);
        keyAgreement.doPhase(EcKeys.decodePublicKey(asPublic), true);
        ContentKeys keys = WebPushEncryptor.deriveContentKeys(keyAgreement.generateSecret(), authSecret, uaPublic,
                asPublic, salt);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keys.cek(), "AES"), new GCMParameterSpec(128, keys.nonce()));
        byte[] record = cipher.doFinal(ciphertext);
        assertEquals(0x02, record[record.length - 1], "last record delimiter");
        return Arrays.copyOf(record, record.length - 1);
    }

    @Test
    void userAgentKeysOfTheTestVectorMatch() throws GeneralSecurityException {
        // sanity check of the key helpers: the RFC's ua_private belongs to its ua_public
        KeyAgreement keyAgreement = KeyAgreement.getInstance("ECDH");
        keyAgreement.init(EcKeys.decodePrivateKey(fromBase64Url(UA_PRIVATE)));
        keyAgreement.doPhase(EcKeys.decodePublicKey(fromBase64Url(AS_PUBLIC)), true);
        assertEquals(ECDH_SECRET, base64Url(keyAgreement.generateSecret()));
    }
}
