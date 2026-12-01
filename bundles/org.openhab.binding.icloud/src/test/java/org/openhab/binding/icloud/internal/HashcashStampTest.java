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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link HashcashStamp}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class HashcashStampTest {

    @Test
    void whenChallengeThenStampHasFormAndLeadingZeroBits() throws Exception {
        String stamp = HashcashStamp.compute(10, "challenge-1", Instant.parse("2026-11-28T12:34:56Z"));

        assertTrue(stamp.matches("1:10:20261128123456:challenge-1::\\d+"), stamp);
        byte[] hash = MessageDigest.getInstance("SHA-1").digest(stamp.getBytes(StandardCharsets.US_ASCII));
        assertTrue(HashcashStamp.leadingZeroBits(hash) >= 10);
    }

    @Test
    void whenLeadingZeroBitsCountedThenPartialBytesAreIncluded() {
        assertEquals(8 + 3, HashcashStamp.leadingZeroBits(new byte[] { 0, 0x10, (byte) 0xFF }));
        assertEquals(16, HashcashStamp.leadingZeroBits(new byte[] { 0, 0, (byte) 0x80 }));
        assertEquals(0, HashcashStamp.leadingZeroBits(new byte[] { (byte) 0x80 }));
    }

    @Test
    void whenInterruptedDuringSearchThenItEndsPromptlyWithInterruptedException() throws Exception {
        java.util.concurrent.atomic.AtomicReference<Throwable> outcome = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        // 32 bits take hours to find
        Thread worker = new Thread(() -> {
            try {
                HashcashStamp.compute(HashcashStamp.MAX_BITS, "never", Instant.now());
            } catch (InterruptedException | HashcashStamp.UnsupportedChallengeException e) {
                outcome.set(e);
            } finally {
                done.countDown();
            }
        }, "hashcash-test");
        worker.setDaemon(true);
        worker.start();

        worker.interrupt();

        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS), "search must end after the interrupt");
        assertInstanceOf(InterruptedException.class, outcome.get());
    }

    @Test
    void whenMoreThanTheMaximumOfBitsThenNothingIsComputed() {
        assertEquals(32, HashcashStamp.MAX_BITS);

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                () -> assertThrows(HashcashStamp.UnsupportedChallengeException.class,
                        () -> HashcashStamp.compute(33, "challenge", Instant.now())));
    }

    @Test
    void whenExactlyTheMaximumOfBitsThenItIsComputed() throws Exception {
        // a hash function of only zero bits makes the 32 bit search end at once
        String stamp = HashcashStamp.compute(32, "challenge", Instant.parse("2026-11-28T12:34:56Z"),
                input -> new byte[20]);

        assertEquals("1:32:20261128123456:challenge::0", stamp);
    }
}
