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
package org.openhab.io.openhabcloud.internal.socketio;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests the bounds of the randomized delays of {@link Backoff}.
 *
 * @author Holger Friedrich - Initial contribution
 */
@NonNullByDefault
class BackoffTest {

    private final Backoff backoff = new Backoff(2_000, 60_000, 0.75);

    @Test
    void delayDoublesWithEveryAttempt() {
        assertDelayBetween(500, 3_500);
        assertDelayBetween(1_000, 7_000);
        assertDelayBetween(2_000, 14_000);
        assertDelayBetween(4_000, 28_000);
    }

    @Test
    void delayIsLimitedToTheMaximum() {
        for (int i = 0; i < 5; i++) {
            backoff.nextDelay();
        }

        for (int i = 0; i < 1_000; i++) {
            assertDelayBetween(15_000, 60_000);
        }
    }

    @Test
    void resetStartsOver() {
        for (int i = 0; i < 10; i++) {
            backoff.nextDelay();
        }

        backoff.reset();

        assertDelayBetween(500, 3_500);
    }

    private void assertDelayBetween(long min, long max) {
        assertThat(backoff.nextDelay(), allOf(greaterThanOrEqualTo(min), lessThanOrEqualTo(max)));
    }
}
