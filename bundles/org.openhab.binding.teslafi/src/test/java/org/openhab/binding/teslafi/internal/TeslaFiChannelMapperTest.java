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
package org.openhab.binding.teslafi.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.teslafi.internal.TeslaFiBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PointType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The answers here are made up in the shape of real ones; no recorded data is used.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class TeslaFiChannelMapperTest {

    private static final String PARKED = """
            {"carState":"Idling","vin":"5YJ3E7EK0MF000000","display_name":"Test car","measure":"metric",
             "temperature":"C","pressure":"","odometer":"1234.5","battery_level":"50.73","usable_battery_level":null,
             "battery_range":"200.5","charging_state":"Disconnected","speed":null,"shift_state":"None",
             "locked":"1","df":"0","dr":"1","fd_window":"0","rp_window":"2","ft":"0","rt":"1",
             "inside_temp":"20.10","outside_temp":"1.5","is_climate_on":"2","sentry_mode":"0",
             "tpms_front_left":"38.1","latitude":"48.5","longitude":"9.25",
             "car_version":"2026.38.6 abc","newVersion":" ","newVersionStatus":"",
             "destination_name":null,"minutes_to_arrival":null,
             "tesla_request_counter":{"data_source":"cache","rate_limit":{"reset_in_seconds":60}}}
            """;

    private Map<String, State> map(String json) {
        return TeslaFiChannelMapper.map(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void textAndNumbers() {
        Map<String, State> r = map(PARKED);
        assertEquals(new StringType("Idling"), r.get(CHANNEL_VEHICLE_STATE));
        assertEquals(new StringType("Test car"), r.get(CHANNEL_VEHICLE_NAME));
        assertEquals(new QuantityType<>(50.73, Units.PERCENT), r.get(CHANNEL_BATTERY_LEVEL));
        assertEquals(new QuantityType<>(1234.5, ImperialUnits.MILE), r.get(CHANNEL_ODOMETER));
        assertEquals(new QuantityType<>(20.10, SIUnits.CELSIUS), r.get(CHANNEL_INSIDE_TEMP));
        assertEquals(new StringType("cache"), r.get(CHANNEL_DATA_SOURCE));
    }

    @Test
    void nullAndEmptyValuesAreUndef() {
        Map<String, State> r = map(PARKED);
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_USABLE_BATTERY_LEVEL));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SPEED));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_DESTINATION));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_MINUTES_TO_ARRIVAL));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SHIFT_STATE));
    }

    @Test
    void absentFieldsGiveNoEntry() {
        Map<String, State> r = map("{\"carState\":\"Sleeping\"}");
        assertEquals(new StringType("Sleeping"), r.get(CHANNEL_VEHICLE_STATE));
        assertFalse(r.containsKey(CHANNEL_BATTERY_LEVEL));
        assertFalse(r.containsKey(CHANNEL_LOCATION));
        assertFalse(r.containsKey(CHANNEL_SOFTWARE_UPDATE_AVAILABLE));
    }

    @Test
    void switchesAndContacts() {
        Map<String, State> r = map(PARKED);
        assertEquals(OnOffType.ON, r.get(CHANNEL_DOOR_LOCK));
        assertEquals(OnOffType.OFF, r.get(CHANNEL_SENTRY_MODE));
        assertEquals(OnOffType.ON, r.get(CHANNEL_CLIMATE));
        assertEquals(OnOffType.OFF, r.get(CHANNEL_FRONT_TRUNK));
        assertEquals(OnOffType.ON, r.get(CHANNEL_REAR_TRUNK));
        assertEquals(OpenClosedType.CLOSED, r.get(CHANNEL_DRIVER_FRONT_DOOR));
        assertEquals(OpenClosedType.OPEN, r.get(CHANNEL_DRIVER_REAR_DOOR));
        assertEquals(OpenClosedType.CLOSED, r.get(CHANNEL_FRONT_DRIVER_WINDOW));
        assertEquals(OpenClosedType.OPEN, r.get(CHANNEL_REAR_PASSENGER_WINDOW));
    }

    @Test
    void climateIsOnOnlyForTwo() {
        assertEquals(OnOffType.OFF, map("{\"carState\":\"Idling\",\"is_climate_on\":\"1\"}").get(CHANNEL_CLIMATE));
        assertEquals(OnOffType.OFF, map("{\"carState\":\"Idling\",\"is_climate_on\":\"0\"}").get(CHANNEL_CLIMATE));
        assertEquals(UnDefType.UNDEF, map("{\"carState\":\"Idling\",\"is_climate_on\":null}").get(CHANNEL_CLIMATE));
    }

    @Test
    void locationNeedsBothValidCoordinates() {
        assertEquals(new PointType(new DecimalType(48.5), new DecimalType(9.25)), map(PARKED).get(CHANNEL_LOCATION));
        assertEquals(UnDefType.UNDEF,
                map("{\"carState\":\"Idling\",\"latitude\":\"99\",\"longitude\":\"9\"}").get(CHANNEL_LOCATION));
        assertEquals(UnDefType.UNDEF,
                map("{\"carState\":\"Idling\",\"latitude\":\"x\",\"longitude\":\"9\"}").get(CHANNEL_LOCATION));
    }

    @Test
    void distancesAndSpeedAreMilesWhateverMeasureSays() {
        for (String measure : new String[] { "metric", "imperial" }) {
            Map<String, State> r = map("{\"carState\":\"Idling\",\"measure\":\"" + measure
                    + "\",\"odometer\":\"100\",\"speed\":\"31.06\",\"battery_range\":\"128.0\","
                    + "\"pressure\":\"bar\",\"tpms_front_left\":\"2.6\"}");
            assertEquals(new QuantityType<>(100.0, ImperialUnits.MILE), r.get(CHANNEL_ODOMETER));
            assertEquals(new QuantityType<>(31.06, ImperialUnits.MILES_PER_HOUR), r.get(CHANNEL_SPEED));
            assertEquals(new QuantityType<>(128.0, ImperialUnits.MILE), r.get(CHANNEL_BATTERY_RANGE));
            assertEquals(new QuantityType<>(2.6, Units.BAR), r.get(CHANNEL_TPMS_PRESSURE_FL));
        }
    }

    @Test
    void milesConvertToKilometres() {
        QuantityType<?> odometer = (QuantityType<?>) map("{\"carState\":\"Idling\",\"odometer\":\"12345.678\"}")
                .get(CHANNEL_ODOMETER);
        QuantityType<?> km = odometer.toUnit(MetricPrefix.KILO(SIUnits.METRE));
        assertEquals(19868.4, km.doubleValue(), 0.1);
    }

    @Test
    void sentryModeIsOnForEveryValueButZero() {
        assertEquals(OnOffType.ON, map("{\"carState\":\"Sentry\",\"sentry_mode\":\"3\"}").get(CHANNEL_SENTRY_MODE));
        assertEquals(OnOffType.ON, map("{\"carState\":\"Sentry\",\"sentry_mode\":\"1\"}").get(CHANNEL_SENTRY_MODE));
        assertEquals(OnOffType.OFF, map("{\"carState\":\"Idling\",\"sentry_mode\":\"0\"}").get(CHANNEL_SENTRY_MODE));
        assertEquals(UnDefType.UNDEF, map("{\"carState\":\"Idling\",\"sentry_mode\":\"\"}").get(CHANNEL_SENTRY_MODE));
    }

    @Test
    void lastUpdateIsTheDateOfTheAnswerInTheGivenZone() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        Map<String, State> r = TeslaFiChannelMapper.map(
                JsonParser.parseString("{\"carState\":\"Idling\",\"Date\":\"2026-01-15 15:36:18\"}").getAsJsonObject(),
                berlin);
        assertEquals(new DateTimeType(ZonedDateTime.of(2026, 1, 15, 15, 36, 18, 0, berlin)),
                r.get(CHANNEL_LAST_UPDATE));
        assertEquals(UnDefType.UNDEF, map("{\"carState\":\"Idling\",\"Date\":\"yesterday\"}").get(CHANNEL_LAST_UPDATE));
        assertEquals(UnDefType.UNDEF, map("{\"carState\":\"Idling\",\"Date\":\"\"}").get(CHANNEL_LAST_UPDATE));
        assertTrue(!map("{\"carState\":\"Idling\"}").containsKey(CHANNEL_LAST_UPDATE));
    }

    @Test
    void emptyPressureUnitMeansPsi() {
        assertEquals(new QuantityType<>(38.1, ImperialUnits.POUND_FORCE_SQUARE_INCH),
                map(PARKED).get(CHANNEL_TPMS_PRESSURE_FL));
    }

    @Test
    void blankNewVersionMeansNoUpdate() {
        Map<String, State> r = map(PARKED);
        assertEquals(new StringType("2026.38.6"), r.get(CHANNEL_CAR_VERSION));
        assertEquals(OnOffType.OFF, r.get(CHANNEL_SOFTWARE_UPDATE_AVAILABLE));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SOFTWARE_UPDATE_VERSION));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SOFTWARE_UPDATE_STATUS));
    }

    @Test
    void offeredVersionIsAnUpdate() {
        Map<String, State> r = map("{\"carState\":\"Idling\",\"car_version\":\"2026.38.6 abc\","
                + "\"newVersion\":\"2026.44.1 def\",\"newVersionStatus\":\"installing\"}");
        assertEquals(OnOffType.ON, r.get(CHANNEL_SOFTWARE_UPDATE_AVAILABLE));
        assertEquals(new StringType("2026.44.1"), r.get(CHANNEL_SOFTWARE_UPDATE_VERSION));
        assertEquals(new StringType("installing"), r.get(CHANNEL_SOFTWARE_UPDATE_STATUS));
    }

    @Test
    void offerOfTheInstalledVersionIsNoUpdate() {
        Map<String, State> r = map(
                "{\"carState\":\"Idling\",\"car_version\":\"2026.44.1 abc\",\"newVersion\":\"2026.44.1 abc\"}");
        assertEquals(OnOffType.OFF, r.get(CHANNEL_SOFTWARE_UPDATE_AVAILABLE));
    }

    @Test
    void minutesToArrival() {
        Map<String, State> r = map(
                "{\"carState\":\"Driving\",\"destination_name\":\"Somewhere\"," + "\"minutes_to_arrival\":\"12.5\"}");
        assertEquals(new StringType("Somewhere"), r.get(CHANNEL_DESTINATION));
        assertEquals(new QuantityType<>(12.5, Units.MINUTE), r.get(CHANNEL_MINUTES_TO_ARRIVAL));
    }

    @Test
    void garbageNumberIsUndef() {
        assertEquals(UnDefType.UNDEF,
                map("{\"carState\":\"Idling\",\"battery_level\":\"abc\"}").get(CHANNEL_BATTERY_LEVEL));
    }

    @Test
    void observationFollowsTheAnswer() {
        JsonObject a = JsonParser.parseString(
                "{\"carState\":\"Driving\",\"shift_state\":\"D\",\"is_user_present\":\"1\",\"destination_name\":\"X\"}")
                .getAsJsonObject();
        assertEquals(new TeslaFiPollSchedule.Observation("Driving", "D", true, "X"), TeslaFiChannelMapper.observe(a));
    }

    @Test
    void dataAgeAndStaleFlagFollowTheDateOfTheAnswer() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        State date = new DateTimeType(ZonedDateTime.of(2026, 1, 15, 10, 0, 0, 0, berlin));
        Instant tenMinutesLater = ZonedDateTime.of(2026, 1, 15, 10, 10, 0, 0, berlin).toInstant();
        Instant twentyMinutesLater = ZonedDateTime.of(2026, 1, 15, 10, 20, 30, 0, berlin).toInstant();
        Duration limit = Duration.ofMinutes(15);

        Map<String, State> fresh = TeslaFiChannelMapper.staleness(date, tenMinutesLater, limit);
        assertEquals(new QuantityType<>(10.0, Units.MINUTE), fresh.get(CHANNEL_DATA_AGE));
        assertEquals(OnOffType.OFF, fresh.get(CHANNEL_DATA_STALE));

        Map<String, State> old = TeslaFiChannelMapper.staleness(date, twentyMinutesLater, limit);
        assertEquals(new QuantityType<>(20.5, Units.MINUTE), old.get(CHANNEL_DATA_AGE));
        assertEquals(OnOffType.ON, old.get(CHANNEL_DATA_STALE));
    }

    @Test
    void noDateMeansUnknownAge() {
        Map<String, State> r = TeslaFiChannelMapper.staleness(UnDefType.UNDEF, Instant.now(), Duration.ofMinutes(15));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_DATA_AGE));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_DATA_STALE));
    }

    @Test
    void aDateInTheFutureCountsAsAgeZero() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        State date = new DateTimeType(ZonedDateTime.of(2026, 1, 15, 10, 5, 0, 0, berlin));
        Instant earlier = ZonedDateTime.of(2026, 1, 15, 10, 0, 0, 0, berlin).toInstant();
        Map<String, State> r = TeslaFiChannelMapper.staleness(date, earlier, Duration.ofMinutes(15));
        assertEquals(new QuantityType<>(0.0, Units.MINUTE), r.get(CHANNEL_DATA_AGE));
        assertEquals(OnOffType.OFF, r.get(CHANNEL_DATA_STALE));
    }

    @Test
    public void chargeTimeIsInHoursAndChargeRateInMilesPerHour() {
        JsonObject answer = new JsonObject();
        answer.addProperty("time_to_full_charge", "0.333");
        answer.addProperty("charge_rate", "355");

        Map<String, State> r = TeslaFiChannelMapper.map(answer);

        assertEquals(new QuantityType<>(0.333, Units.HOUR), r.get(CHANNEL_TIME_TO_FULL_CHARGE));
        assertEquals(new QuantityType<>(355, ImperialUnits.MILES_PER_HOUR), r.get(CHANNEL_CHARGE_RATE));
    }
}
