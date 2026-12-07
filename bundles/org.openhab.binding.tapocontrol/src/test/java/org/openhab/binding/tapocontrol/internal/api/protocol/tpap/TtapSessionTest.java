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

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode.ERR_DATA_DECRYPTING;

import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;

/**
 * Cross-implementation vectors for {@link TtapSession}: the AES/CCM payloads must match the python-kasa TPAP
 * reference byte-for-byte, so a device talking to openHAB sees exactly the same stream as when talking to the app.
 *
 * @author Simmon Yau - Initial contribution
 */
class TtapSessionTest {

    private static final String SHARED_KEY = "1b95b65b38893184eb937db062c484172b51250470b7776fe8cb4b51355b429c";

    private static final String PLAINTEXT1 = "{\"method\":\"get_device_info\",\"params\":null,\"requestTimeMils\":1}";
    private static final String VECTOR_PAYLOAD1 = "00000000c2564c6503fbadf0129fa304e67b38ae27b6abfbcec161b5d49bc9fe"
            + "69974528a5c07b40b6c1b7b61ed699f667cd01654179dcf0ea046b8344d3fac7f9564d409ad564ef5b66a75a0a04cf32c3e1";
    private static final String VECTOR_PAYLOAD2 = "0000000173d8f0e90b3585c5f58e91df6d5818bd435911a57115";

    private static String toHex(byte[] data) {
        return HexFormat.of().formatHex(data);
    }

    @Test
    void encryptMatchesReferenceVector() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);
        assertTrue(session.isHandshakeComplete());
        assertEquals("stok-test", session.getSessionId());

        TtapSession.EncryptedPayload first = session.encryptRequest(PLAINTEXT1);
        assertEquals(0, first.sequence());
        assertEquals(VECTOR_PAYLOAD1, toHex(first.data()));

        // the sequence counter advances with every request
        TtapSession.EncryptedPayload second = session.encryptRequest("second");
        assertEquals(1, second.sequence());
        assertEquals(VECTOR_PAYLOAD2, toHex(second.data()));
    }

    @Test
    void decryptRoundTrip() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);

        assertEquals(PLAINTEXT1, session.decryptResponse(hex(VECTOR_PAYLOAD1), 0));
        assertEquals("second", session.decryptResponse(hex(VECTOR_PAYLOAD2), 1));
    }

    @Test
    void decryptOutOfOrderResponse() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);
        session.encryptRequest(PLAINTEXT1);

        // the nonce is taken from the sequence prefix of the response, so an out-of-order reply still decrypts
        assertEquals(PLAINTEXT1, session.decryptResponse(hex(VECTOR_PAYLOAD1), 99));
    }

    @Test
    void decryptTooShortPayload() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);

        TapoErrorHandler error = assertThrows(TapoErrorHandler.class, () -> session.decryptResponse(new byte[19], 0));
        assertEquals(ERR_DATA_DECRYPTING, error.getError());
    }

    @Test
    void resetClearsSession() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);
        assertTrue(session.isHandshakeComplete());

        session.reset();
        assertFalse(session.isHandshakeComplete());
        assertEquals("", session.getSessionId());
    }

    @Test
    void concurrentEncryptionReservesSequencesAtomically() throws Exception {
        TtapSession session = new TtapSession("test");
        session.establish("stok-test", Spake2p.hexToByteArray(SHARED_KEY), 0);

        int threadCount = 8;
        int callsPerThread = 500;
        Set<Integer> seenSequences = ConcurrentHashMap.newKeySet();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (int t = 0; t < threadCount; t++) {
                executor.submit(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < callsPerThread; i++) {
                            seenSequences.add(session.encryptRequest("payload-" + i).sequence());
                        }
                    } catch (Throwable e) {
                        failure.compareAndSet(null, e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(30, TimeUnit.SECONDS), "concurrent encryption did not finish in time");
            assertNull(failure.get());
            // every call must have reserved a distinct sequence - concurrent readers must not reuse a nonce
            assertEquals(threadCount * callsPerThread, seenSequences.size());
        } finally {
            executor.shutdownNow();
        }
    }

    private static byte[] hex(String value) {
        return Spake2p.hexToByteArray(value);
    }
}
