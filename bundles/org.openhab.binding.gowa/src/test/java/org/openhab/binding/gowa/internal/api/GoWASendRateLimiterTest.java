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
package org.openhab.binding.gowa.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.gowa.internal.api.GoWAApiException.Kind;

/**
 * Tests {@link GoWASendRateLimiter} with a fake clock, so no real time passes.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class GoWASendRateLimiterTest {

    private static final long SECOND = 1_000_000_000L;

    private final AtomicLong clock = new AtomicLong(5 * SECOND);
    private final List<Long> sleeps = new ArrayList<>();

    private GoWASendRateLimiter limiter(long intervalSeconds) {
        return new GoWASendRateLimiter(intervalSeconds, clock::get, nanos -> {
            sleeps.add(nanos);
            clock.addAndGet(nanos);
        });
    }

    @Test
    void firstSendIsNotDelayed() throws Exception {
        limiter(3).acquire();
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void secondImmediateSendWaitsForTheInterval() throws Exception {
        GoWASendRateLimiter limiter = limiter(3);
        limiter.acquire();
        limiter.acquire();
        assertEquals(List.of(3 * SECOND), sleeps);
    }

    @Test
    void burstIsSpacedOutEvenly() throws Exception {
        GoWASendRateLimiter limiter = limiter(2);
        for (int i = 0; i < 4; i++) {
            limiter.acquire();
        }
        assertEquals(List.of(2 * SECOND, 2 * SECOND, 2 * SECOND), sleeps);
    }

    @Test
    void onlyTheRemainingTimeIsWaited() throws Exception {
        GoWASendRateLimiter limiter = limiter(3);
        limiter.acquire();
        clock.addAndGet(2 * SECOND);
        limiter.acquire();
        assertEquals(List.of(SECOND), sleeps);
    }

    @Test
    void noWaitAfterTheIntervalHasPassed() throws Exception {
        GoWASendRateLimiter limiter = limiter(3);
        limiter.acquire();
        clock.addAndGet(10 * SECOND);
        limiter.acquire();
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void zeroIntervalNeverWaits() throws Exception {
        GoWASendRateLimiter limiter = limiter(0);
        limiter.acquire();
        limiter.acquire();
        limiter.acquire();
        assertTrue(sleeps.isEmpty());
    }

    @Test
    void blockedLimiterRefusesUntilThePauseHasPassed() throws Exception {
        GoWASendRateLimiter limiter = limiter(0);
        limiter.blockFor(30);

        clock.addAndGet(10 * SECOND);
        assertEquals(Kind.PAUSED, assertThrows(GoWAApiException.class, limiter::acquire).getKind());

        clock.addAndGet(21 * SECOND);
        limiter.acquire();
        limiter.acquire();
    }

    @Test
    void interruptWhileWaitingIsPassedOn() throws Exception {
        GoWASendRateLimiter limiter = new GoWASendRateLimiter(3, clock::get, nanos -> {
            throw new InterruptedException();
        });
        limiter.acquire();
        assertThrows(InterruptedException.class, limiter::acquire);
    }
}
