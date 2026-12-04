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
package org.openhab.binding.icloud.internal.auth;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Tests {@link TwoFactorMethod#fromConfig(String)}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class TwoFactorMethodTest {

    @ParameterizedTest
    @CsvSource(value = { "sms,SMS", "SMS,SMS", " sms ,SMS", "auto,AUTO", "AUTO,AUTO", "voice,AUTO", ",AUTO" })
    void whenValueThenMethodIsChosen(String value, TwoFactorMethod expected) {
        assertEquals(expected, TwoFactorMethod.fromConfig(value));
    }

    @Test
    void whenNullOrBlankThenAuto() {
        assertEquals(TwoFactorMethod.AUTO, TwoFactorMethod.fromConfig(null));
        assertEquals(TwoFactorMethod.AUTO, TwoFactorMethod.fromConfig("   "));
    }
}
