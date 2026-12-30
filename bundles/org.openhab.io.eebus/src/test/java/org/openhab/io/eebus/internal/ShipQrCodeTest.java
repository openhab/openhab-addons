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
package org.openhab.io.eebus.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link ShipQrCode}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
class ShipQrCodeTest {

    @Test
    void followsTheInstallationProcessFormat() {
        assertEquals(
                "SHIP;SKI:5555 AAAA FFFF 1111 CCCC 3333 EEEE DDDD 9999 2222;ID:i:12345_u:123abc456def;"
                        + "BRAND:Example-Brand;TYPE:Heatpump;MODEL:E1234;ENDSHIP;",
                ShipQrCode.text("5555AAAAFFFF1111CCCC3333EEEEDDDD99992222", "i:12345_u:123abc456def", "Example-Brand",
                        "Heatpump", "E1234"));
    }
}
