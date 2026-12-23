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
package org.openhab.binding.emby.internal.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyThrottleTest {

    @Test
    public void firstCallProceedsThenSameKeyIsBlocked() {
        EmbyThrottle throttle = new EmbyThrottle(1000);
        assertThat(throttle.shouldProceed("updateCurrentTime"), is(true));
        assertThat(throttle.shouldProceed("updateCurrentTime"), is(false));
    }

    @Test
    public void differentKeysAreIndependent() {
        EmbyThrottle throttle = new EmbyThrottle(1000);
        assertThat(throttle.shouldProceed("updateCurrentTime"), is(true));
        assertThat(throttle.shouldProceed("updateDuration"), is(true));
        assertThat(throttle.shouldProceed("updateCurrentTime"), is(false));
    }
}
