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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.openhab.binding.teslafi.internal.TeslaFiBindingConstants.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Answers recorded from a real car and scrubbed: VIN, name, position, destination, odometer, dates and the telemetry
 * that could be matched to a trip are replaced by generic values; the structure, the nulls and the units are as
 * TeslaFi sent them.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class TeslaFiRecordedAnswersTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private Map<String, State> map(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/answers/" + name + ".json")) {
            if (in == null) {
                throw new IOException("missing fixture " + name);
            }
            JsonObject answer = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return TeslaFiChannelMapper.map(answer, ZONE);
        }
    }

    @Test
    void parkedCar() throws IOException {
        Map<String, State> r = map("idle");
        assertEquals(new StringType("Idling"), r.get(CHANNEL_VEHICLE_STATE));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SHIFT_STATE));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_SPEED));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_DESTINATION));
        assertEquals(OnOffType.ON, r.get(CHANNEL_DOOR_LOCK));
        assertEquals(OnOffType.OFF, r.get(CHANNEL_SENTRY_MODE));
        assertEquals(new DateTimeType(ZonedDateTime.of(2026, 1, 15, 10, 0, 0, 0, ZONE)), r.get(CHANNEL_LAST_UPDATE));
    }

    @Test
    void sentryModeIsReportedAsThree() throws IOException {
        Map<String, State> r = map("sentry");
        assertEquals(new StringType("Sentry"), r.get(CHANNEL_VEHICLE_STATE));
        assertEquals(OnOffType.ON, r.get(CHANNEL_SENTRY_MODE));
    }

    @Test
    void sleepingCarKeepsItsRoute() throws IOException {
        Map<String, State> r = map("sleeping");
        assertEquals(new StringType("Sleeping"), r.get(CHANNEL_VEHICLE_STATE));
        assertEquals(new StringType("Test destination"), r.get(CHANNEL_DESTINATION));
        assertEquals(UnDefType.UNDEF, r.get(CHANNEL_MINUTES_TO_ARRIVAL));
    }

    @Test
    void drivingCarReportsMilesPerHourAlthoughMeasureIsMetric() throws IOException {
        Map<String, State> r = map("driving");
        assertEquals(new StringType("Driving"), r.get(CHANNEL_VEHICLE_STATE));
        assertEquals(new StringType("D"), r.get(CHANNEL_SHIFT_STATE));
        assertEquals(new StringType("Test destination"), r.get(CHANNEL_DESTINATION));
        assertEquals(new QuantityType<>(15, org.openhab.core.library.unit.Units.MINUTE),
                r.get(CHANNEL_MINUTES_TO_ARRIVAL));

        // the display of the car showed 50 km/h at the time of this answer
        QuantityType<?> speed = (QuantityType<?>) r.get(CHANNEL_SPEED);
        assertEquals(new QuantityType<>(31.06, ImperialUnits.MILES_PER_HOUR), speed);
        QuantityType<?> kmh = speed == null ? null : speed.toUnit(SIUnits.KILOMETRE_PER_HOUR);
        assertEquals(50.0, kmh == null ? 0 : kmh.doubleValue(), 0.1);

        // TeslaFi sends the odometer in miles too (checked against the dashboard of a real car)
        QuantityType<?> odometer = (QuantityType<?>) r.get(CHANNEL_ODOMETER);
        assertEquals(new QuantityType<>(12345.678, ImperialUnits.MILE), odometer);
        QuantityType<?> km = odometer == null ? null : odometer.toUnit(MetricPrefix.KILO(SIUnits.METRE));
        assertEquals(19868.4, km == null ? 0 : km.doubleValue(), 0.1);
    }
}
