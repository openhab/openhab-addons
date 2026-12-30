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

/**
 * Tests for {@link XSensePath}.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class XSensePathTest {

    private static final String ACCOUNT = "user@example.com";

    @Test
    public void pathIsBuiltPerLevel() {
        XSensePath account = XSensePath.account(ACCOUNT);
        assertEquals("{\"account\":\"user@example.com\"}", account.toJson());
        assertEquals(ACCOUNT, account.getUniqueId());

        XSensePath device = account.withHome("h1", "My Home").withStation("SN123", "Hallway").withDevice("DEV1",
                "Kitchen");
        assertEquals("{\"account\":\"user@example.com\",\"home\":{\"id\":\"h1\",\"name\":\"My Home\"},"
                + "\"station\":{\"sn\":\"SN123\",\"name\":\"Hallway\"},"
                + "\"device\":{\"sn\":\"DEV1\",\"name\":\"Kitchen\"}}", device.toJson());
        assertEquals("user@example.com/h1/SN123/DEV1", device.getUniqueId());
    }

    @Test
    public void missingNamesAreOmittedAndSpecialCharactersEscaped() {
        XSensePath path = XSensePath.account(ACCOUNT).withHome("h1", "Say \"Home\"").withStation("SN123", null);
        assertEquals("{\"account\":\"user@example.com\",\"home\":{\"id\":\"h1\",\"name\":\"Say \\\"Home\\\"\"},"
                + "\"station\":{\"sn\":\"SN123\"}}", path.toJson());
    }
}
