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
package org.openhab.binding.tapocontrol.internal.api.protocol.tpap;

import static org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode.*;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import org.bouncycastle.crypto.DataLengthException;
import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.modes.CCMBlockCipher;
import org.bouncycastle.crypto.modes.CCMModeCipher;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Session state and payload encryption for the TPAP protocol (aes_128_ccm only).
 * <p>
 * The session key and base nonce are derived from the SPAKE2+ shared key with
 * HKDF-SHA256. Every wire payload is {@code seq(4 bytes big-endian) || AES/CCM
 * ciphertext} where the CCM nonce is the first 8 bytes of the base nonce plus
 * the sequence as a 4-byte big-endian integer. When decrypting, the sequence in
 * the response prefix selects the nonce (the device may answer out of order).
 * <p>
 * The state methods are synchronized: requests run on virtual threads while logins and session recovery
 * reset the same state, and encryptRequest must reserve each sequence atomically so that overlapping
 * calls cannot reuse a nonce.
 *
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
class TtapSession {
    private static final int TAG_LENGTH_BYTES = 16;
    private static final int NONCE_LENGTH = 12;
    private static final int KEY_LENGTH = 16;

    private static final byte[] KEY_SALT = "tp-kdf-salt-aes128-key".getBytes(StandardCharsets.UTF_8);
    private static final byte[] KEY_INFO = "tp-kdf-info-aes128-key".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NONCE_SALT = "tp-kdf-salt-aes128-iv".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NONCE_INFO = "tp-kdf-info-aes128-iv".getBytes(StandardCharsets.UTF_8);

    private final Logger logger = LoggerFactory.getLogger(TtapSession.class);
    private final String uid;

    private String sessionId = "";
    private long sequence = 0L;
    private byte[] key = new byte[0];
    private byte[] baseNonce = new byte[0];

    /**
     * Encrypted wire payload: the 4-byte big-endian sequence prefix followed by
     * the AES/CCM ciphertext, plus the sequence that was used.
     */
    record EncryptedPayload(byte[] data, int sequence) {
    }

    TtapSession(String uid) {
        this.uid = uid;
    }

    /************************
     * SESSION STATE
     ************************/

    /* reset all session data (logout or session loss) */
    synchronized void reset() {
        logger.trace("({}) reset TtapSession", uid);
        sessionId = "";
        sequence = 0L;
        key = new byte[0];
        baseNonce = new byte[0];
    }

    /**
     * Store the session id and derive the encryption key and base nonce from
     * the SPAKE2+ shared key.
     */
    synchronized void establish(String sessionId, byte[] sharedKey, long startSeq) throws TapoErrorHandler {
        try {
            this.sessionId = sessionId;
            this.sequence = startSeq;
            this.key = Spake2p.hkdfSha256(sharedKey, KEY_SALT, KEY_INFO, KEY_LENGTH);
            this.baseNonce = Spake2p.hkdfSha256(sharedKey, NONCE_SALT, NONCE_INFO, NONCE_LENGTH);
        } catch (GeneralSecurityException e) {
            logger.debug("({}) exception deriving session keys '{}'", uid, e.toString());
            reset();
            throw new TapoErrorHandler(ERR_DATA_ENCRYPTING, "could not derive TPAP session keys");
        }
    }

    /************************
     * ENCODING / DECODING
     ************************/

    /**
     * Encrypt a request payload. The sequence used for the nonce is returned so
     * the matching response can be decrypted.
     */
    synchronized EncryptedPayload encryptRequest(String payload) throws TapoErrorHandler {
        int seq = (int) (sequence & 0xFFFFFFFFL);
        byte[] encrypted = aesCcm(true, key, nonceFromBase(baseNonce, seq), payload.getBytes(StandardCharsets.UTF_8));
        sequence++;
        return new EncryptedPayload(concat(Spake2p.bigEndian32(seq), encrypted), seq);
    }

    /**
     * Decrypt a response payload. The sequence in the 4-byte prefix selects the
     * nonce; a mismatch with the request sequence is only logged because the
     * device may answer requests out of order.
     */
    synchronized String decryptResponse(byte[] payload, int requestSequence) throws TapoErrorHandler {
        if (payload.length < 4 + TAG_LENGTH_BYTES) {
            throw new TapoErrorHandler(ERR_DATA_DECRYPTING, "TPAP response too short");
        }
        int responseSequence = ((payload[0] & 0xFF) << 24) | ((payload[1] & 0xFF) << 16) | ((payload[2] & 0xFF) << 8)
                | (payload[3] & 0xFF);
        if (responseSequence != requestSequence) {
            logger.debug("({}) device returned unexpected rseq {} (expected {})", uid, responseSequence,
                    requestSequence);
        }
        byte[] nonce = nonceFromBase(baseNonce, responseSequence);
        byte[] plaintext = aesCcm(false, key, nonce, Arrays.copyOfRange(payload, 4, payload.length));
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    /************************
     * GET VALUES
     ************************/

    synchronized String getSessionId() {
        return sessionId;
    }

    synchronized boolean isHandshakeComplete() {
        return !sessionId.isBlank() && key.length == KEY_LENGTH && baseNonce.length == NONCE_LENGTH;
    }

    private static byte[] nonceFromBase(byte[] baseNonce, long seq) {
        byte[] nonce = Arrays.copyOfRange(baseNonce, 0, baseNonce.length - 4);
        return concat(nonce, Spake2p.bigEndian32((int) (seq & 0xFFFFFFFFL)));
    }

    /* the platform JCE has no AES/CCM transformation, so use BouncyCastle's low-level cipher */
    private byte[] aesCcm(boolean forEncryption, byte[] key, byte[] nonce, byte[] data) throws TapoErrorHandler {
        CCMModeCipher cipher = CCMBlockCipher.newInstance(AESEngine.newInstance());
        cipher.init(forEncryption, new AEADParameters(new KeyParameter(key), TAG_LENGTH_BYTES * 8, nonce, new byte[0]));
        byte[] output = new byte[cipher.getOutputSize(data.length)];
        int length;
        try {
            length = cipher.processBytes(data, 0, data.length, output, 0);
            length += cipher.doFinal(output, length);
        } catch (InvalidCipherTextException e) {
            logger.debug("({}) exception decrypting payload '{}'", uid, e.toString());
            throw new TapoErrorHandler(ERR_DATA_DECRYPTING, "TPAP response could not be decrypted");
        } catch (DataLengthException e) {
            throw new TapoErrorHandler(ERR_DATA_ENCRYPTING, "TPAP payload has an invalid length");
        }
        return Arrays.copyOf(output, length);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }
}
