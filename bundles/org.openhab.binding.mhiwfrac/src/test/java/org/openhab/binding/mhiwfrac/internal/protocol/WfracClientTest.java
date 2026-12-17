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
package org.openhab.binding.mhiwfrac.internal.protocol;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;

/**
 * Tests of the request envelope and registration of {@link WfracClient}.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class WfracClientTest {
    private static final String MAC = FakeUnit.MAC;

    @Test
    void v2EnvelopeOnlyForWriteCommands() throws Exception {
        FakeUnit u = new FakeUnit();
        u.mcu = "142";
        WfracClient c = new WfracClient(u, MAC, "own-uuid", 1000);
        c.setAccountMode(AccountMode.V2);
        c.setMac(MAC);
        c.getStatus();
        c.setStatus(MAC, AirconStatCodec.encode(new AirconState()));

        JsonObject read = WfracDeviceTest.last(u, "getAirconStat");
        assertEquals("1.0", read.get("apiVer").getAsString());
        assertEquals("own-uuid", read.get("operatorId").getAsString());
        assertFalse(read.has("opemode"), "no opemode on a read");
        WfracDeviceTest.assertV2Write(u);
    }

    @Test
    void registrationFallsBackToOtherFormat() throws Exception {
        FakeUnit u = new FakeUnit();
        u.mcu = "142"; // V2 unit
        WfracClient c = new WfracClient(u, MAC, "own-uuid", 1000);
        c.setMac(MAC);
        c.setAccountMode(AccountMode.V1);

        WfracClient.Registration r = c.register(MAC, "Europe/Berlin");

        assertEquals(0, r.code);
        assertEquals(AccountMode.V2, r.mode);
        assertTrue(r.fallback);
        assertEquals(AccountMode.V2, c.accountMode(), "client stays on V2");
    }
}
