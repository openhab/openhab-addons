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
package org.openhab.binding.verisure.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.dto.VerisureInstallationsDTO.Owainstallation;

import com.google.gson.JsonParser;

/**
 * Tests the parsing of the installations of an account.
 *
 * @author Jan Gustafsson - Initial contribution
 */
@NonNullByDefault
public class VerisureInstallationsTest {

    @Test
    public void installationsAreRead() {
        String json = """
                {"data":{"account":{"owainstallations":[{"giid":"123456789","alias":"Home","type":"V"}]}}}
                """;

        List<Owainstallation> installations = VerisureSession.getOwaInstallations(JsonParser.parseString(json));

        assertNotNull(installations);
        assertEquals(1, installations.size());
        assertEquals("123456789", installations.get(0).getGiid());
    }

    @Test
    public void errorResponseHasNoInstallations() {
        String noInstallations = """
                {"errors":[{"message":"Request Failed"}],"data":{"account":{"owainstallations":null}}}
                """;
        String noAccount = """
                {"errors":[{"message":"Request Failed"}],"data":{"account":null}}
                """;
        String nullData = """
                {"errors":[{"message":"Request Failed"}],"data":null}
                """;
        String noData = """
                {"errors":[{"message":"Request Failed"}]}
                """;

        for (String json : List.of(noInstallations, noAccount, nullData, noData, "null", "[]")) {
            assertNull(VerisureSession.getOwaInstallations(JsonParser.parseString(json)));
        }
        assertNull(VerisureSession.getOwaInstallations(null));
    }

    @Test
    public void accountWithoutInstallationsGivesAnEmptyList() {
        List<Owainstallation> installations = VerisureSession
                .getOwaInstallations(JsonParser.parseString("[{\"data\":{\"account\":{\"owainstallations\":[]}}}]"));

        assertNotNull(installations);
        assertTrue(installations.isEmpty());
    }
}
