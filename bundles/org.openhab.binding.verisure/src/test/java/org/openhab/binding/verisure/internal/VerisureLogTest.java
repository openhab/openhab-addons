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

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests that the PIN code is not written to the log.
 *
 * @author Jan Gustafsson - Initial contribution
 */
@NonNullByDefault
public class VerisureLogTest {

    @Test
    public void pinCodeIsHidden() {
        assertEquals("[{\"variables\":{\"giid\":\"123\",\"code\":\"***\"},\"query\":\"mutation(code: $code)\"}]",
                VerisureSession.hidePinCode(
                        "[{\"variables\":{\"giid\":\"123\",\"code\":\"123456\"},\"query\":\"mutation(code: $code)\"}]"));
        assertEquals("{\"input\":{\"code\": \"***\"}}",
                VerisureSession.hidePinCode("{\"input\":{\"code\": \"1234\"}}"));
    }

    @Test
    public void dataWithoutPinCodeIsUnchanged() {
        String data = "[{\"operationName\":\"ArmState\",\"variables\":{\"giid\":\"123\"}}]";
        assertEquals(data, VerisureSession.hidePinCode(data));
    }
}
