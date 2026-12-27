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
package org.openhab.binding.mielecloud.internal.webservice;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class RequestBudgetTest {
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final Clock clock = mock(Clock.class);

    @BeforeEach
    public void setUp() {
        when(clock.millis()).thenAnswer(invocation -> now.get());
    }

    private void advanceSeconds(long seconds) {
        now.addAndGet(seconds * 1000);
    }

    @Test
    public void grantsRequestsUpToTheLimitWithinTheWindowAndRefusesTheNext() {
        // given:
        var budget = new RequestBudget(clock, 3, WINDOW);

        // when/then:
        assertTrue(budget.tryAcquire());
        assertTrue(budget.tryAcquire());
        assertTrue(budget.tryAcquire());
        assertFalse(budget.tryAcquire());
    }

    @Test
    public void slotsFreeUpOnceTheGrantsLeaveTheWindow() {
        // given:
        var budget = new RequestBudget(clock, 3, WINDOW);
        assertTrue(budget.tryAcquire());
        assertTrue(budget.tryAcquire());
        assertTrue(budget.tryAcquire());

        // when:
        advanceSeconds(59);
        assertFalse(budget.tryAcquire());
        advanceSeconds(1);

        // then:
        assertTrue(budget.tryAcquire());
    }

    @Test
    public void onlyTheGrantsOlderThanTheWindowLeave() {
        // given:
        var budget = new RequestBudget(clock, 3, WINDOW);
        assertTrue(budget.tryAcquire()); // t = 0
        advanceSeconds(30);
        assertTrue(budget.tryAcquire()); // t = 30
        advanceSeconds(15);
        assertTrue(budget.tryAcquire()); // t = 45

        // when:
        advanceSeconds(16); // t = 61: only the first grant has left

        // then:
        assertTrue(budget.tryAcquire());
        assertFalse(budget.tryAcquire());
    }

    @Test
    public void reportsTheSecondsUntilARequestIsGranted() {
        // given:
        var budget = new RequestBudget(clock, 2, WINDOW);
        assertEquals(0, budget.secondsUntilFree());
        assertTrue(budget.tryAcquire()); // t = 0
        advanceSeconds(10);
        assertTrue(budget.tryAcquire()); // t = 10

        // when:
        advanceSeconds(10); // t = 20

        // then: the first grant leaves at t = 60
        assertEquals(40, budget.secondsUntilFree());
    }

    @Test
    public void aServiceUnavailableAnswerPausesForOneMinuteAndTheNextOnesDoubleItUpToTenMinutes() {
        // given:
        var budget = new RequestBudget(clock, 5, WINDOW);

        // when/then:
        assertEquals(Duration.ofMinutes(1), budget.rateLimited());
        assertFalse(budget.tryAcquire());
        advanceSeconds(60);
        assertTrue(budget.tryAcquire());

        assertEquals(Duration.ofMinutes(2), budget.rateLimited());
        advanceSeconds(120);
        assertEquals(Duration.ofMinutes(4), budget.rateLimited());
        advanceSeconds(240);
        assertEquals(Duration.ofMinutes(8), budget.rateLimited());
        advanceSeconds(480);
        assertEquals(Duration.ofMinutes(10), budget.rateLimited());
        advanceSeconds(600);
        assertEquals(Duration.ofMinutes(10), budget.rateLimited());
    }

    @Test
    public void aSuccessEndsTheGrowthOfThePause() {
        // given:
        var budget = new RequestBudget(clock, 5, WINDOW);
        assertEquals(Duration.ofMinutes(1), budget.rateLimited());
        advanceSeconds(60);
        assertEquals(Duration.ofMinutes(2), budget.rateLimited());
        advanceSeconds(120);

        // when:
        budget.succeeded();

        // then:
        assertEquals(Duration.ofMinutes(1), budget.rateLimited());
    }

    @Test
    public void aServiceUnavailableAnswerDuringAPauseDoesNotLengthenIt() {
        // given: four requests were on their way when the first answer came back
        var budget = new RequestBudget(clock, 5, WINDOW);
        assertEquals(Duration.ofMinutes(1), budget.rateLimited());

        // when:
        advanceSeconds(10);
        var remaining = budget.rateLimited();

        // then:
        assertEquals(Duration.ofSeconds(50), remaining);
        advanceSeconds(50);
        assertTrue(budget.tryAcquire());
    }

    @Test
    public void raisingTheLimitTakesEffectAtOnce() {
        // given:
        var budget = new RequestBudget(clock, 1, WINDOW);
        assertTrue(budget.tryAcquire());
        assertFalse(budget.tryAcquire());

        // when:
        budget.setLimit(2);

        // then:
        assertTrue(budget.tryAcquire());
    }

    @Test
    public void loweringTheLimitBelowTheGrantsInTheWindowWaitsForTheOldGrantsToLeave() {
        // given:
        var budget = new RequestBudget(clock, 3, WINDOW);
        assertTrue(budget.tryAcquire()); // t = 0
        advanceSeconds(10);
        assertTrue(budget.tryAcquire()); // t = 10
        advanceSeconds(10);
        assertTrue(budget.tryAcquire()); // t = 20

        // when:
        budget.setLimit(1);
        advanceSeconds(41); // t = 61: the grants of t = 10 and t = 20 are still inside

        // then: the slot frees when only the newest grant could be left in the window
        assertEquals(19, budget.secondsUntilFree());
        assertFalse(budget.tryAcquire());
        advanceSeconds(20);
        assertTrue(budget.tryAcquire());
    }

    @Test
    public void aLimitBelowOneIsRaisedToOne() {
        // given:
        var budget = new RequestBudget(clock, 0, WINDOW);

        // when/then:
        assertEquals(1, budget.getLimit());
        budget.setLimit(-3);
        assertEquals(1, budget.getLimit());
        assertTrue(budget.tryAcquire());
        assertFalse(budget.tryAcquire());
    }

    @Test
    public void acquireReturnsAtOnceWhenASlotIsFree() {
        // given:
        var budget = new RequestBudget(clock, 1, WINDOW);

        // when/then:
        assertTrue(budget.acquire(Duration.ofSeconds(30)));
    }

    @Test
    public void acquireFailsAtOnceWhenTheNextSlotComesAfterTheTimeout() {
        // given:
        var budget = new RequestBudget(clock, 1, WINDOW);
        assertTrue(budget.tryAcquire());

        // when/then: the slot frees in 60 s, the caller waits at most 30 s
        assertFalse(budget.acquire(Duration.ofSeconds(30)));
    }

    @Test
    public void acquireFailsAtOnceWhileAPauseOutlastsTheTimeout() {
        // given:
        var budget = new RequestBudget(clock, 5, WINDOW);
        budget.rateLimited();

        // when/then:
        assertFalse(budget.acquire(Duration.ofSeconds(30)));
    }

    @Test
    public void acquireWaitsForASlotThatFreesWithinTheTimeout() {
        // given: a short real window, because acquire sleeps
        var budget = new RequestBudget(Clock.systemUTC(), 1, Duration.ofMillis(200));
        assertTrue(budget.tryAcquire());

        // when:
        long start = System.nanoTime();
        boolean acquired = budget.acquire(Duration.ofSeconds(5));
        long waitedMillis = (System.nanoTime() - start) / 1_000_000;

        // then:
        assertTrue(acquired);
        assertTrue(waitedMillis >= 150, "acquire did not wait for the window: " + waitedMillis + " ms");
    }

    @Test
    public void anUnlimitedBudgetNeverRefusesButStillPauses() {
        // given:
        var budget = RequestBudget.unlimited();

        // when/then:
        for (int i = 0; i < 1000; i++) {
            assertTrue(budget.tryAcquire());
        }
        budget.rateLimited();
        assertFalse(budget.tryAcquire());
    }

    @Test
    public void aRequestThatKeepsASlotFreeLeavesItForOthers() {
        // given:
        var budget = new RequestBudget(clock, 3, WINDOW);

        // when/then:
        assertTrue(budget.tryAcquireKeepingFree(1));
        assertTrue(budget.tryAcquireKeepingFree(1));
        assertFalse(budget.tryAcquireKeepingFree(1));
        assertTrue(budget.tryAcquire());
        assertFalse(budget.tryAcquire());
    }

    @Test
    public void aLimitOfOneLeavesNothingToReserve() {
        // given:
        var budget = new RequestBudget(clock, 1, WINDOW);

        // when/then:
        assertTrue(budget.tryAcquireKeepingFree(1));
        assertFalse(budget.tryAcquireKeepingFree(1));
    }

    @Test
    public void reportsTheSecondsUntilARequestThatKeepsASlotFreeIsGranted() {
        // given:
        var budget = new RequestBudget(clock, 2, WINDOW);
        assertTrue(budget.tryAcquire()); // t = 0
        advanceSeconds(20);

        // when/then: a plain request would be granted at once, one that keeps a slot free waits for the first grant
        assertFalse(budget.tryAcquireKeepingFree(1));
        assertEquals(0, budget.secondsUntilFree());
        assertEquals(40, budget.secondsUntilFreeKeeping(1));
    }
}
