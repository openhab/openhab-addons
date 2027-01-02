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

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Encrypts WebPush messages as specified by RFC 8291 (Message Encryption for Web Push), using the
 * {@code aes128gcm} content coding of RFC 8188 with a single record.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class WebPushEncryptor {

    public static final String CONTENT_ENCODING = "aes128gcm";
    public static final int AUTH_SECRET_LENGTH = 16;
    public static final int RECORD_SIZE = 4096;

    private static final int SALT_LENGTH = 16;
    private static final int TAG_LENGTH = 16;
    private static final int KEY_LENGTH = 16;
    private static final int NONCE_LENGTH = 12;
    private static final byte LAST_RECORD_DELIMITER = 0x02;
    private static final int HEADER_LENGTH = SALT_LENGTH + 4 + 1 + EcKeys.PUBLIC_KEY_LENGTH;

    /**
     * Largest plaintext that fits into the single record: the record holds the plaintext, the padding
     * delimiter and the GCM tag, and the whole message (header + record) must not exceed 4096 bytes,
     * which is the limit push services guarantee (RFC 8030 section 7.2).
     */
    public static final int MAX_PLAINTEXT_LENGTH = RECORD_SIZE - HEADER_LENGTH - TAG_LENGTH - 1;

    private static final byte[] KEY_INFO_PREFIX = "WebPush: info\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CEK_INFO = "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NONCE_INFO = "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII);

    private final SecureRandom random = new SecureRandom();

    /**
     * Encrypts a message for a subscription.
     *
     * @param plaintext the message, at most {@link #MAX_PLAINTEXT_LENGTH} bytes
     * @param uaPublic the subscription's {@code p256dh} key (uncompressed point, 65 bytes)
     * @param authSecret the subscription's {@code auth} secret (16 bytes)
     * @return the complete request body ({@code aes128gcm} header followed by the encrypted record)
     * @throws IllegalArgumentException if the plaintext is too large or the subscription keys are malformed
     * @throws GeneralSecurityException if encryption fails, e.g. because {@code uaPublic} is not a valid P-256 point
     */
    public byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret) throws GeneralSecurityException {
        byte[] salt = new byte[SALT_LENGTH];
        random.nextBytes(salt);
        return encrypt(plaintext, uaPublic, authSecret, EcKeys.generateKeyPair(), salt);
    }

    /**
     * Encrypts with a given ephemeral key pair and salt. Both must be fresh for every message; this variant
     * exists so tests can reproduce the RFC 8291 test vector.
     */
    byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret, KeyPair asKeyPair, byte[] salt)
            throws GeneralSecurityException {
        if (plaintext.length > MAX_PLAINTEXT_LENGTH) {
            throw new IllegalArgumentException(
                    "Plaintext of " + plaintext.length + " bytes exceeds " + MAX_PLAINTEXT_LENGTH + " bytes");
        }
        if (authSecret.length != AUTH_SECRET_LENGTH) {
            throw new IllegalArgumentException("Auth secret must be " + AUTH_SECRET_LENGTH + " bytes");
        }
        ECPublicKey uaPublicKey = EcKeys.decodePublicKey(uaPublic);
        byte[] asPublic = EcKeys.encodePublicKey((ECPublicKey) asKeyPair.getPublic());

        KeyAgreement keyAgreement = KeyAgreement.getInstance("ECDH");
        keyAgreement.init(asKeyPair.getPrivate());
        keyAgreement.doPhase(uaPublicKey, true);
        byte[] ecdhSecret = keyAgreement.generateSecret();

        ContentKeys keys = deriveContentKeys(ecdhSecret, authSecret, uaPublic, asPublic, salt);

        byte[] record = Arrays.copyOf(plaintext, plaintext.length + 1);
        record[plaintext.length] = LAST_RECORD_DELIMITER;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keys.cek(), "AES"),
                new GCMParameterSpec(TAG_LENGTH * 8, keys.nonce()));
        byte[] ciphertext = cipher.doFinal(record);

        ByteArrayOutputStream body = new ByteArrayOutputStream(HEADER_LENGTH + ciphertext.length);
        body.writeBytes(salt);
        body.writeBytes(ByteBuffer.allocate(4).putInt(RECORD_SIZE).array());
        body.write(asPublic.length);
        body.writeBytes(asPublic);
        body.writeBytes(ciphertext);
        return body.toByteArray();
    }

    /**
     * Key derivation of RFC 8291 section 3.4. The nonce is not XORed with a sequence number because there is
     * only one record (sequence number 0).
     */
    static ContentKeys deriveContentKeys(byte[] ecdhSecret, byte[] authSecret, byte[] uaPublic, byte[] asPublic,
            byte[] salt) throws GeneralSecurityException {
        byte[] prkKey = hmacSha256(authSecret, ecdhSecret);
        byte[] ikm = hmacSha256(prkKey, concat(KEY_INFO_PREFIX, uaPublic, asPublic, new byte[] { 1 }));
        byte[] prk = hmacSha256(salt, ikm);
        byte[] cek = Arrays.copyOf(hmacSha256(prk, concat(CEK_INFO, new byte[] { 1 })), KEY_LENGTH);
        byte[] nonce = Arrays.copyOf(hmacSha256(prk, concat(NONCE_INFO, new byte[] { 1 })), NONCE_LENGTH);
        return new ContentKeys(cek, nonce);
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    record ContentKeys(byte[] cek, byte[] nonce) {
    }
}
