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
package org.openhab.binding.amazonechocontrol.internal.connection;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * The {@link ThrottlePauseTest} contains tests for the pause after a throttled request
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class ThrottlePauseTest {
    private Duration now = Duration.ofDays(-1);
    private final ThrottlePause pause = new ThrottlePause(() -> now.toNanos());

    @Test
    public void testNothingIsPausedBeforeTheFirstThrottledRequest() {
        assertThat(pause.isOver(), is(true));
    }

    @Test
    public void testThePauseEndsAfterItsLength() {
        pause.start();

        now = now.plus(ThrottlePause.LENGTH).minusNanos(1);
        assertThat(pause.isOver(), is(false));
        now = now.plusNanos(1);
        assertThat(pause.isOver(), is(true));
    }

    @Test
    public void testAnotherThrottledRequestStartsAFullPause() {
        pause.start();
        now = now.plus(ThrottlePause.LENGTH);
        pause.start();

        now = now.plus(ThrottlePause.LENGTH).minusNanos(1);

        assertThat(pause.isOver(), is(false));
    }
}
