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

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the VAPID key pair from a {@link Storage}, generating and persisting it on first use. The key pair
 * must stay stable: every device registration is bound to its public key.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class VapidKeyStorage {

    static final String KEY_PRIVATE = "privateKey";
    static final String KEY_PUBLIC = "publicKey";

    private final Logger logger = LoggerFactory.getLogger(VapidKeyStorage.class);
    private final Storage<String> storage;

    public VapidKeyStorage(Storage<String> storage) {
        this.storage = storage;
    }

    /**
     * Returns the stored key pair, or generates and stores a new one if none exists or the stored one is
     * unreadable.
     */
    public synchronized KeyPair getOrCreateKeyPair() throws GeneralSecurityException {
        String privateKey = storage.get(KEY_PRIVATE);
        String publicKey = storage.get(KEY_PUBLIC);
        if (privateKey != null && publicKey != null) {
            try {
                return decode(privateKey, publicKey);
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                logger.warn("Stored VAPID key pair is unreadable, generating a new one; all devices must register "
                        + "again: {}", e.getMessage());
            }
        }
        KeyPair keyPair = EcKeys.generateKeyPair();
        Base64.Encoder encoder = Base64.getEncoder();
        storage.put(KEY_PRIVATE, encoder.encodeToString(keyPair.getPrivate().getEncoded()));
        storage.put(KEY_PUBLIC, encoder.encodeToString(keyPair.getPublic().getEncoded()));
        logger.info("Generated a new VAPID key pair");
        return keyPair;
    }

    private static KeyPair decode(String privateKey, String publicKey) throws GeneralSecurityException {
        Base64.Decoder decoder = Base64.getDecoder();
        KeyFactory keyFactory = KeyFactory.getInstance("EC");
        PrivateKey privKey = keyFactory.generatePrivate(new PKCS8EncodedKeySpec(decoder.decode(privateKey)));
        PublicKey pubKey = keyFactory.generatePublic(new X509EncodedKeySpec(decoder.decode(publicKey)));
        if (!(pubKey instanceof ECPublicKey ecKey) || ecKey.getParams().getCurve().getField().getFieldSize() != 256) {
            throw new GeneralSecurityException("Stored public key is not a P-256 key");
        }
        return new KeyPair(pubKey, privKey);
    }
}
