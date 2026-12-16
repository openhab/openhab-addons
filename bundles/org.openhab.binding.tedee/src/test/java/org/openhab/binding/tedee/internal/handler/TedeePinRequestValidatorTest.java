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
package org.openhab.binding.tedee.internal.handler;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.handler.TedeePinRequestValidator.InvalidPinRequestException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the API-specific rules applied by {@link TedeePinRequestValidator}.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
class TedeePinRequestValidatorTest {

    @Test
    void shouldAcceptValidCloudRequest() {
        assertDoesNotThrow(() -> TedeePinRequestValidator.checkCloudRequest(request("""
                {"pin":"918273","alias":"Cleaner","startDate":"2021-10-01T00:00:00.000Z","endDate":null,
                 "dayStartTime":"2021-10-01T10:00:00Z","dayEndTime":"2021-10-01T18:00:00","weekDays":31}
                """)));
    }

    @Test
    void shouldRejectCloudPinThatIsTooSimple() {
        assertInvalidCloud("{\"pin\":\"12345\",\"alias\":\"Cleaner\"}");
        assertInvalidCloud("{\"pin\":\"98765\",\"alias\":\"Cleaner\"}");
        assertInvalidCloud("{\"pin\":\"11222\",\"alias\":\"Cleaner\"}");
    }

    @Test
    void shouldRejectCloudRequestWithoutAlias() {
        assertInvalidCloud("{\"pin\":\"918273\",\"alias\":\"\"}");
    }

    @Test
    void shouldRejectCloudDatesThatAreNotIsoDateTimes() {
        assertInvalidCloud("{\"pin\":\"918273\",\"alias\":\"Cleaner\",\"startDate\":1748390400}");
        assertInvalidCloud("{\"pin\":\"918273\",\"alias\":\"Cleaner\",\"endDate\":\"2021-12-31\"}");
        assertInvalidCloud("{\"pin\":\"918273\",\"alias\":\"Cleaner\",\"dayStartTime\":\"10:00\"}");
    }

    @Test
    void shouldAcceptValidLocalRequest() {
        assertDoesNotThrow(() -> TedeePinRequestValidator.checkLocalRequest(request("""
                {"pin":"12345","alias":"","startDate":1748390400,"endDate":1756166400,
                 "dayStartTime":28800,"dayEndTime":57600}
                """)));
        assertDoesNotThrow(() -> TedeePinRequestValidator
                .checkLocalRequest(request("{\"pin\":\"12345\",\"alias\":\"\",\"startDate\":null,\"endDate\":0}")));
    }

    @Test
    void shouldRejectLocalValuesOutsideTheBridgeRange() {
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"startDate\":\"2021-10-01T00:00:00Z\"}");
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"startDate\":-1}");
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"dayStartTime\":86400}");
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"dayEndTime\":1.5}");
    }

    @Test
    void shouldRejectLocalWindowsThatEndBeforeTheyStart() {
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"startDate\":200,\"endDate\":100}");
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"dayStartTime\":57600,\"dayEndTime\":28800}");
    }

    @Test
    void shouldRejectLocalAliasLongerThan32Bytes() {
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"" + "ä".repeat(17) + "\"}");
    }

    @Test
    void shouldRejectPinWithWrongLengthForBothApis() {
        assertInvalidLocal("{\"pin\":\"1234\",\"alias\":\"\"}");
        assertInvalidCloud("{\"pin\":\"918273645\",\"alias\":\"Cleaner\"}");
    }

    private static void assertInvalidCloud(String json) {
        assertThrows(InvalidPinRequestException.class, () -> TedeePinRequestValidator.checkCloudRequest(request(json)));
    }

    private static void assertInvalidLocal(String json) {
        assertThrows(InvalidPinRequestException.class, () -> TedeePinRequestValidator.checkLocalRequest(request(json)));
    }

    private static JsonObject request(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
