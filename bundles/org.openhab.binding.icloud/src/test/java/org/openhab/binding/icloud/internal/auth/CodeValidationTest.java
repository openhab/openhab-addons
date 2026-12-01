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

import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.SessionResponse;

/**
 * Tests {@link CodeValidation}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class CodeValidationTest {

    private static SessionResponse response(int status, String body) {
        return new SessionResponse(status, HttpHeaders.of(Map.of(), (a, b) -> true), body);
    }

    @ParameterizedTest
    @CsvSource({ "200", "204", "250", "409" })
    void whenSuccessOrFurtherStepThenCodeIsValidated(int status) {
        assertEquals(new CodeResult.Accepted(), CodeValidation.classify(response(status, "")));
    }

    @Test
    void whenStatus400ThenWrongCode() {
        assertEquals(new CodeResult.WrongCode(), CodeValidation.classify(response(400, "{}")));
    }

    @Test
    void whenStatus412WithLocationThenRepairRequired() {
        SessionResponse withLocation = new SessionResponse(412,
                HttpHeaders.of(Map.of("Location", List.of("https://idmsa.apple.com/repair")), (a, b) -> true), "");

        assertEquals(new CodeResult.RepairRequired(), CodeValidation.classify(withLocation));
    }

    @Test
    void whenStatus412WithoutLocationThenApiError() {
        assertEquals(new CodeResult.ApiError(412), CodeValidation.classify(response(412, "")));
    }

    @ParameterizedTest
    @CsvSource({ "500", "503" })
    void whenServerErrorThenTemporary(int status) {
        assertEquals(new CodeResult.Temporary(), CodeValidation.classify(response(status, "")));
    }

    @Test
    void whenOtherStatusThenApiError() {
        assertEquals(new CodeResult.ApiError(404), CodeValidation.classify(response(404, "")));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "{\"tooManyCodesSent\":true}|TOO_MANY_CODES_SENT",
            "{\"securityCode\":{\"tooManyCodesSent\":true}}|TOO_MANY_CODES_SENT",
            "{\"tooManyCodesLock\":\"tooManySecurityCodes\"}|TOO_MANY_CODES_SENT",
            "{\"securityCode\":{\"tooManyCodesValidated\":true}}|TOO_MANY_CODES_VALIDATED",
            "{\"securityCodeLocked\":true}|CODE_ENTRY_LOCKED", "{}|CODE_ENTRY_LOCKED", "not json|CODE_ENTRY_LOCKED" })
    void whenStatus423ThenLockReasonComesFromStructuredKeys(String body, LockReason reason) {
        assertEquals(new CodeResult.Locked(reason), CodeValidation.classify(response(423, body)));
    }
}
