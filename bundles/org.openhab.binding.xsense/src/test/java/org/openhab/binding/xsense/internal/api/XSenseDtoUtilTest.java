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
package org.openhab.binding.xsense.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link XSenseDtoUtil}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseDtoUtilTest {

    @Test
    public void orDefaultReturnsValueWhenPresent() {
        assertEquals("value", XSenseDtoUtil.orDefault("value", "fallback"));
    }

    @Test
    public void orDefaultReturnsFallbackWhenNull() {
        assertEquals("fallback", XSenseDtoUtil.orDefault(null, "fallback"));
    }

    @Test
    public void textArgumentContainsNoArgumentSeparators() {
        assertEquals("Haus Garten 1", XSenseDtoUtil.toTextArgument("Haus, \"Garten\" [1]"));
    }

    @Test
    public void textArgumentFallsBackWhenNothingIsLeft() {
        assertEquals("SN1", XSenseDtoUtil.toTextArgument(null, "SN1"));
        assertEquals("SN1", XSenseDtoUtil.toTextArgument(" ", "SN1"));
        assertEquals("SN1", XSenseDtoUtil.toTextArgument("[,]", "SN1"));
        assertEquals("Hall", XSenseDtoUtil.toTextArgument("Hall", "SN1"));
    }
}
