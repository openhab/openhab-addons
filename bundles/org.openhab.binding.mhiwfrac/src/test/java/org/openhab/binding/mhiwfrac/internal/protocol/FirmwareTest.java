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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.google.gson.JsonObject;

/**
 * Tests the account management rule of {@link Firmware} against the {@link TestVectors}.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
class FirmwareTest {

    static Stream<JsonObject> firmwareVectors() {
        return TestVectors.section("firmware");
    }

    @ParameterizedTest(name = "firmware vector {index}")
    @MethodSource("firmwareVectors")
    void accountModeMatchesReference(JsonObject vector) {
        Integer model = vector.get("model").isJsonNull() ? null : vector.get("model").getAsInt();
        Firmware fw = new Firmware("WF-RAC", vector.get("wireless").getAsString(), vector.get("mcu").getAsString());
        assertEquals(vector.get("expected").getAsString(), fw.accountMode(model).id(), "rule for " + vector);
    }
}
