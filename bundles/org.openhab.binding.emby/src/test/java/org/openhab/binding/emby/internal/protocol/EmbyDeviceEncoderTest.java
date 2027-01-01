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
package org.openhab.binding.emby.internal.protocol;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class EmbyDeviceEncoderTest {

    private final EmbyDeviceEncoder encoder = new EmbyDeviceEncoder();

    @Test
    public void encodesHyphensInUuid() {
        assertThat(encoder.encodeDeviceID("06cf283d-0eae-4021-849e-b6e90eeb21c7"),
                is("06cf283dUYHJKU0eaeUYHJKU4021UYHJKU849eUYHJKUb6e90eeb21c7"));
    }

    @Test
    public void leavesAlphanumericUnchanged() {
        assertThat(encoder.encodeDeviceID("LivingRoomTV1"), is("LivingRoomTV1"));
    }
}
