/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.ZoneId;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tedee.internal.handler.TedeePinRequestValidator.InvalidPinRequestException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests the API-specific rules and access window conversion applied by {@link TedeePinRequestValidator}.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
class TedeePinRequestValidatorTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    @Test
    void shouldConvertCloudAccessWindow() {
        JsonObject converted = TedeePinRequestValidator.toCloudRequest(request("""
                {"pin":"918273","alias":"Cleaner","startDate":"2026-01-01T08:00","endDate":"2026-02-01T00:00:00Z",
                 "dayStartTime":"08:00","dayEndTime":"18:30:15","weekDays":31}
                """), ZONE);

        assertEquals(request("""
                {"pin":"918273","alias":"Cleaner","startDate":"2026-01-01T08:00:00+01:00",
                 "endDate":"2026-02-01T00:00:00Z","dayStartTime":"2000-01-01T08:00:00Z",
                 "dayEndTime":"2000-01-01T18:30:15Z","weekDays":31}
                """), converted);
    }

    @Test
    void shouldConvertLocalAccessWindow() {
        JsonObject converted = TedeePinRequestValidator.toLocalRequest(request("""
                {"pin":"12345","alias":"","startDate":"2025-05-28T02:00","endDate":"2025-08-26T00:00:00Z",
                 "dayStartTime":"08:00","dayEndTime":"16:00","weekDays":127}
                """), ZONE);

        assertEquals(request("""
                {"pin":"12345","alias":"","startDate":1748390400,"endDate":1756166400,
                 "dayStartTime":28800,"dayEndTime":57600,"weekDays":127}
                """), converted);
    }

    @Test
    void shouldOmitUnboundedValues() {
        String json = "{\"pin\":\"918273\",\"alias\":\"Cleaner\",\"startDate\":null,\"endDate\":\"\",\"dayStartTime\":\" \"}";
        JsonObject expected = request("{\"pin\":\"918273\",\"alias\":\"Cleaner\"}");

        assertEquals(expected, TedeePinRequestValidator.toCloudRequest(request(json), ZONE));
        assertEquals(expected, TedeePinRequestValidator.toLocalRequest(request(json), ZONE));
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
    void shouldRejectMalformedDatesAndTimesForBothApis() {
        for (String window : new String[] { "\"startDate\":1748390400", "\"endDate\":\"2026-12-31\"",
                "\"startDate\":\"tomorrow\"", "\"dayStartTime\":28800", "\"dayStartTime\":\"8 am\"",
                "\"dayEndTime\":\"24:00\"" }) {
            assertInvalidCloud("{\"pin\":\"918273\",\"alias\":\"Cleaner\"," + window + "}");
            assertInvalidLocal("{\"pin\":\"918273\",\"alias\":\"Cleaner\"," + window + "}");
        }
    }

    @Test
    void shouldRejectEndDateNotAfterStartDateForBothApis() {
        String json = "{\"pin\":\"918273\",\"alias\":\"Cleaner\",\"startDate\":\"2026-02-01T00:00\",\"endDate\":\"2026-01-01T00:00\"}";
        assertInvalidCloud(json);
        assertInvalidLocal(json);
    }

    @Test
    void shouldRejectLocalDatesOutsideTheBridgeRange() {
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"startDate\":\"1969-12-31T23:00:00Z\"}");
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"endDate\":\"2040-01-01T00:00:00Z\"}");
    }

    @Test
    void shouldRejectLocalDailyWindowThatEndsBeforeItStarts() {
        assertInvalidLocal("{\"pin\":\"12345\",\"alias\":\"\",\"dayStartTime\":\"16:00\",\"dayEndTime\":\"08:00\"}");
    }

    @Test
    void shouldRejectMidnightAsDailyLimitForLocalApiOnly() {
        for (String window : new String[] { "\"dayStartTime\":\"00:00\"", "\"dayEndTime\":\"00:00:00\"",
                "\"dayStartTime\":\"00:00\",\"dayEndTime\":\"08:00\"",
                "\"dayStartTime\":\"18:00\",\"dayEndTime\":\"00:00\"" }) {
            String json = "{\"pin\":\"918273\",\"alias\":\"Cleaner\"," + window + "}";
            assertInvalidLocal(json);
            assertDoesNotThrow(() -> TedeePinRequestValidator.toCloudRequest(request(json), ZONE));
        }
    }

    @Test
    void shouldAcceptLocalDailyLimitsNextToMidnight() {
        JsonObject converted = TedeePinRequestValidator.toLocalRequest(request(
                "{\"pin\":\"918273\",\"alias\":\"\",\"dayStartTime\":\"00:00:01\",\"dayEndTime\":\"23:59:59\"}"), ZONE);

        assertEquals(1, converted.get("dayStartTime").getAsInt());
        assertEquals(86399, converted.get("dayEndTime").getAsInt());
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
        assertThrows(InvalidPinRequestException.class,
                () -> TedeePinRequestValidator.toCloudRequest(request(json), ZONE));
    }

    private static void assertInvalidLocal(String json) {
        assertThrows(InvalidPinRequestException.class,
                () -> TedeePinRequestValidator.toLocalRequest(request(json), ZONE));
    }

    private static JsonObject request(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
