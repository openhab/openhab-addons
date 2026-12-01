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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.function.UnaryOperator;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Computes the {@code X-APPLE-HC} stamp that Apple asks for with a hashcash challenge: SHA-1 of the stamp has at least
 * {@code bits} leading zero bits.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class HashcashStamp {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);

    /** The interrupt flag is checked every 1024 attempts. */
    private static final long INTERRUPT_CHECK_MASK = 0x3FF;

    private HashcashStamp() {
    }

    /** Largest number of leading zero bits that is computed. A search takes about 2^bits hash calculations. */
    public static final int MAX_BITS = 32;

    /** Apple asked for more work than the binding is willing to do. */
    public static class UnsupportedChallengeException extends Exception {
        private static final long serialVersionUID = 1L;

        UnsupportedChallengeException(int bits) {
            super("Hashcash challenge with " + bits + " bits is not supported");
        }
    }

    /**
     * Searches the counter for which the stamp has the required leading zero bits.
     *
     * @param bits number of leading zero bits Apple requires, at most {@link #MAX_BITS}
     * @param challenge challenge string sent by Apple
     * @param now time put into the stamp
     * @return stamp {@code 1:<bits>:<UTC YYYYMMDDHHMMSS>:<challenge>::<counter>}
     * @throws UnsupportedChallengeException if {@code bits} is above {@link #MAX_BITS}, nothing is computed
     * @throws InterruptedException if the thread was interrupted during the search
     */
    public static String compute(int bits, String challenge, Instant now)
            throws InterruptedException, UnsupportedChallengeException {
        MessageDigest sha1;
        try {
            sha1 = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is not available", e);
        }
        return compute(bits, challenge, now, input -> sha1.digest(input));
    }

    /** Same search with a given hash function, so tests can run the 32 bit case quickly. */
    static String compute(int bits, String challenge, Instant now, UnaryOperator<byte[]> hash)
            throws InterruptedException, UnsupportedChallengeException {
        if (bits > MAX_BITS) {
            throw new UnsupportedChallengeException(bits);
        }
        String prefix = "1:" + bits + ":" + DATE.format(now) + ":" + challenge + "::";
        for (long counter = 0;; counter++) {
            if ((counter & INTERRUPT_CHECK_MASK) == 0 && Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Hashcash search interrupted");
            }
            String stamp = prefix + counter;
            if (leadingZeroBits(hash.apply(stamp.getBytes(StandardCharsets.US_ASCII))) >= bits) {
                return stamp;
            }
        }
    }

    /**
     * @param hash a hash value
     * @return number of leading zero bits of the hash
     */
    static int leadingZeroBits(byte[] hash) {
        int count = 0;
        for (byte b : hash) {
            if (b == 0) {
                count += 8;
                continue;
            }
            return count + Integer.numberOfLeadingZeros(b & 0xFF) - 24;
        }
        return count;
    }
}
