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
package org.openhab.binding.xsense.internal.handler;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.OnOffType;

/**
 * Tests for {@link XSenseChannelState}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSenseChannelStateTest {

    @Test
    public void onlyChangedOrInvalidatedStatesAreReported() {
        XSenseChannelState state = new XSenseChannelState();
        assertTrue(state.update("smoke", OnOffType.OFF));
        assertFalse(state.update("smoke", OnOffType.OFF));
        assertTrue(state.update("smoke", OnOffType.ON));
        // Channels are tracked independently
        assertTrue(state.update("co", OnOffType.ON));
        state.invalidate("smoke");
        assertTrue(state.update("smoke", OnOffType.ON));
        assertFalse(state.update("co", OnOffType.ON));
    }
}
