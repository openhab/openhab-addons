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
package org.openhab.binding.solarforecast;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import javax.measure.quantity.Energy;
import javax.measure.quantity.Power;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.openhab.binding.solarforecast.internal.SolarForecastException;
import org.openhab.binding.solarforecast.internal.actions.SolarForecastActions;
import org.openhab.binding.solarforecast.internal.forecastsolar.ForecastSolarObject;
import org.openhab.binding.solarforecast.internal.forecastsolar.handler.ForecastSolarBridgeMock;
import org.openhab.binding.solarforecast.internal.forecastsolar.handler.ForecastSolarMockFactory;
import org.openhab.binding.solarforecast.internal.forecastsolar.handler.ForecastSolarPlaneMock;
import org.openhab.binding.solarforecast.internal.solcast.SolcastObject.QueryMode;
import org.openhab.binding.solarforecast.internal.utils.Utils;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;

/**
 * The {@link ForecastSolarTest} tests responses from forecast solar object
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@Execution(ExecutionMode.SAME_THREAD)
class ForecastSolarTest {
    private static final double TOLERANCE = 0.001;
    public static final ZoneId TEST_ZONE = ZoneId.of("Europe/Berlin");
    public static final QuantityType<Power> POWER_UNDEF = Utils.getPowerState(-1);
    public static final QuantityType<Energy> ENERGY_UNDEF = Utils.getEnergyState(-1);

    public static final String TOO_EARLY_INDICATOR = "too early";
    public static final String TOO_LATE_INDICATOR = "too late";
    public static final String INVALID_RANGE_INDICATOR = "invalid time range";
    public static final String NO_FORECAST_INDICATOR = "No forecast data";
    public static final String DAY_MISSING_INDICATOR = "not available in forecast";

    @BeforeEach
    void setFixedTime() {
        // Instant matching the date of test resources
        String fixedInstant = "2022-07-17T15:00:00Z";
        Clock fixedClock = Clock.fixed(Instant.parse(fixedInstant), TEST_ZONE);
        Utils.setClock(fixedClock);
    }

    @Test
    void testForecastObject() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 17, 00).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content,
                queryDateTime.toInstant().plus(1, ChronoUnit.DAYS));
        // "2022-07-17 21:32:00": 63583,
        assertEquals(63.583, fo.getDayTotal(queryDateTime.toLocalDate()), TOLERANCE, "Total production");
        // "2022-07-17 17:00:00": 52896,
        assertEquals(52.896, fo.getActualEnergyValue(queryDateTime), TOLERANCE, "Current Production");
        // 63583 - 52896 = 10687
        assertEquals(10.687, fo.getRemainingProduction(queryDateTime), TOLERANCE, "Current Production");
        // sum cross check
        assertEquals(fo.getDayTotal(queryDateTime.toLocalDate()),
                fo.getActualEnergyValue(queryDateTime) + fo.getRemainingProduction(queryDateTime), TOLERANCE,
                "actual + remain = total");

        queryDateTime = LocalDateTime.of(2022, 7, 18, 19, 00).atZone(TEST_ZONE);
        // "2022-07-18 19:00:00": 63067,
        assertEquals(63.067, fo.getActualEnergyValue(queryDateTime), TOLERANCE, "Actual production");
        // "2022-07-18 21:31:00": 65554
        assertEquals(65.554, fo.getDayTotal(queryDateTime.toLocalDate()), TOLERANCE, "Total production");
    }

    @Test
    void testActualPower() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 10, 00).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content,
                queryDateTime.toInstant().plus(1, ChronoUnit.DAYS));
        // "2022-07-17 10:00:00": 4874,
        assertEquals(4.874, fo.getActualPowerValue(queryDateTime), TOLERANCE, "Actual estimation");

        queryDateTime = LocalDateTime.of(2022, 7, 18, 14, 00).atZone(TEST_ZONE);
        // "2022-07-18 14:00:00": 7054,
        assertEquals(7.054, fo.getActualPowerValue(queryDateTime), TOLERANCE, "Actual estimation");
    }

    @Test
    void testInterpolation() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 16, 0).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content,
                queryDateTime.toInstant().plus(1, ChronoUnit.DAYS));

        // test steady value increase
        double previousValue = 0;
        for (int i = 0; i < 60; i++) {
            queryDateTime = queryDateTime.plusMinutes(1);
            assertTrue(previousValue < fo.getActualEnergyValue(queryDateTime));
            previousValue = fo.getActualEnergyValue(queryDateTime);
        }

        queryDateTime = LocalDateTime.of(2022, 7, 18, 6, 23).atZone(TEST_ZONE);
        // "2022-07-18 06:00:00": 132,
        // "2022-07-18 07:00:00": 1188,
        // 1188 - 132 = 1056 | 1056 * 23 / 60 = 404 | 404 + 131 = 535
        assertEquals(0.535, fo.getActualEnergyValue(queryDateTime), 0.002, "Actual estimation");
    }

    @Test
    void testForecastSum() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 16, 23).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content,
                queryDateTime.toInstant().plus(1, ChronoUnit.DAYS));
        QuantityType<Energy> actual = QuantityType.valueOf(0, Units.KILOWATT_HOUR);
        QuantityType<Energy> st = Utils.getEnergyState(fo.getActualEnergyValue(queryDateTime));
        assertTrue(st instanceof QuantityType);
        actual = actual.add(st);
        assertEquals(49.431, actual.floatValue(), TOLERANCE, "Current Production");
        actual = actual.add(st);
        assertEquals(98.862, actual.floatValue(), TOLERANCE, "Doubled Current Production");
    }

    @Test
    void testCornerCases() {
        // invalid object
        ForecastSolarObject fo = new ForecastSolarObject("fs-test");
        ZonedDateTime query = LocalDateTime.of(2022, 7, 17, 16, 23).atZone(TEST_ZONE);
        try {
            double d = fo.getActualEnergyValue(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(INVALID_RANGE_INDICATOR),
                    "Expected: " + INVALID_RANGE_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getRemainingProduction(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(NO_FORECAST_INDICATOR),
                    "Expected: " + NO_FORECAST_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getDayTotal(query.toLocalDate());
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(NO_FORECAST_INDICATOR),
                    "Expected: " + NO_FORECAST_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getDayTotal(query.plusDays(1).toLocalDate());
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(NO_FORECAST_INDICATOR),
                    "Expected: " + NO_FORECAST_INDICATOR + " Received: " + sfe.getMessage());
        }

        // valid object - query date one day too early
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        query = LocalDateTime.of(2022, 7, 16, 23, 59).atZone(TEST_ZONE);
        fo = new ForecastSolarObject("fs-test", content, query.toInstant());
        try {
            double d = fo.getActualEnergyValue(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(TOO_EARLY_INDICATOR),
                    "Expected: " + TOO_EARLY_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getRemainingProduction(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(DAY_MISSING_INDICATOR),
                    "Expected: " + DAY_MISSING_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getActualPowerValue(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(TOO_EARLY_INDICATOR),
                    "Expected: " + TOO_EARLY_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getDayTotal(query.toLocalDate());
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(DAY_MISSING_INDICATOR),
                    "Expected: " + DAY_MISSING_INDICATOR + " Received: " + sfe.getMessage());
        }

        // one minute later we reach a valid date
        query = query.plusMinutes(1);
        assertEquals(63.583, fo.getDayTotal(query.toLocalDate()), TOLERANCE, "Actual out of scope");
        assertEquals(0.0, fo.getActualEnergyValue(query), TOLERANCE, "Actual out of scope");
        assertEquals(63.583, fo.getRemainingProduction(query), TOLERANCE, "Remain out of scope");
        assertEquals(0.0, fo.getActualPowerValue(query), TOLERANCE, "Remain out of scope");

        // valid object - query date one day too late
        query = LocalDateTime.of(2022, 7, 19, 0, 0).atZone(TEST_ZONE);
        try {
            double d = fo.getActualEnergyValue(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(TOO_LATE_INDICATOR),
                    "Expected: " + TOO_LATE_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getRemainingProduction(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(DAY_MISSING_INDICATOR),
                    "Expected: " + DAY_MISSING_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getActualPowerValue(query);
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(TOO_LATE_INDICATOR),
                    "Expected: " + TOO_LATE_INDICATOR + " Received: " + sfe.getMessage());
        }
        try {
            double d = fo.getDayTotal(query.toLocalDate());
            fail("Exception expected instead of " + d);
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains(DAY_MISSING_INDICATOR),
                    "Expected: " + DAY_MISSING_INDICATOR + " Received: " + sfe.getMessage());
        }

        // one minute earlier we reach a valid date
        query = query.minusMinutes(1);
        assertEquals(65.554, fo.getDayTotal(query.toLocalDate()), TOLERANCE, "Actual out of scope");
        assertEquals(65.554, fo.getActualEnergyValue(query), TOLERANCE, "Actual out of scope");
        assertEquals(0.0, fo.getRemainingProduction(query), TOLERANCE, "Remain out of scope");
        assertEquals(0.0, fo.getActualPowerValue(query), TOLERANCE, "Remain out of scope");

        // test times between 2 dates
        query = LocalDateTime.of(2022, 7, 17, 23, 59).atZone(TEST_ZONE);
        assertEquals(63.583, fo.getDayTotal(query.toLocalDate()), TOLERANCE, "Actual out of scope");
        assertEquals(63.583, fo.getActualEnergyValue(query), TOLERANCE, "Actual out of scope");
        assertEquals(0.0, fo.getRemainingProduction(query), TOLERANCE, "Remain out of scope");
        assertEquals(0.0, fo.getActualPowerValue(query), TOLERANCE, "Remain out of scope");
        query = query.plusMinutes(1);
        assertEquals(65.554, fo.getDayTotal(query.toLocalDate()), TOLERANCE, "Actual out of scope");
        assertEquals(0.0, fo.getActualEnergyValue(query), TOLERANCE, "Actual out of scope");
        assertEquals(65.554, fo.getRemainingProduction(query), TOLERANCE, "Remain out of scope");
        assertEquals(0.0, fo.getActualPowerValue(query), TOLERANCE, "Remain out of scope");
    }

    @Test
    void testExceptions() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 16, 23).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content, queryDateTime.toInstant());
        assertEquals("2022-07-17T05:31:00",
                fo.getForecastBegin().atZone(TEST_ZONE).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                "Forecast begin");
        assertEquals("2022-07-18T21:31:00",
                fo.getForecastEnd().atZone(TEST_ZONE).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), "Forecast end");
        assertEquals(QuantityType.valueOf(63.583, Units.KILOWATT_HOUR).toString(),
                fo.getDay(queryDateTime.toLocalDate()).toFullString(), "Actual out of scope");

        queryDateTime = LocalDateTime.of(2022, 7, 10, 0, 0).atZone(TEST_ZONE);
        // "watt_hours_day": {
        // "2022-07-17": 63583,
        // "2022-07-18": 65554
        // }
        try {
            fo.getEnergy(queryDateTime.toInstant(), queryDateTime.plusDays(2).toInstant());
            fail("Too early exception missing");
        } catch (SolarForecastException sfe) {
            String message = sfe.getMessage();
            assertNotNull(message);
            assertTrue(message.contains("not available"), "not available expected: " + sfe.getMessage());
        }
        try {
            fo.getDay(queryDateTime.toLocalDate(), "optimistic");
            fail();
        } catch (IllegalArgumentException e) {
            assertEquals("ForecastSolar doesn't accept arguments", e.getMessage(), "optimistic");
        }
        try {
            fo.getDay(queryDateTime.toLocalDate(), "pessimistic");
            fail();
        } catch (IllegalArgumentException e) {
            assertEquals("ForecastSolar doesn't accept arguments", e.getMessage(), "pessimistic");
        }
        try {
            fo.getDay(queryDateTime.toLocalDate(), "total", "rubbish");
            fail();
        } catch (IllegalArgumentException e) {
            assertEquals("ForecastSolar doesn't accept arguments", e.getMessage(), "rubbish");
        }
    }

    @Test
    void testTimeSeries() {
        String content = FileReader.readFileInString("src/test/resources/forecastsolar/result.json");
        ZonedDateTime queryDateTime = LocalDateTime.of(2022, 7, 17, 16, 23).atZone(TEST_ZONE);
        ForecastSolarObject fo = new ForecastSolarObject("fs-test", content, queryDateTime.toInstant());

        TimeSeries powerSeries = fo.getPowerTimeSeries(QueryMode.AVERAGE);
        Instant now = Utils.now().minus(1, ChronoUnit.HOURS);
        // 24 hours of data plus current hour = 25
        assertEquals(25, powerSeries.size());
        powerSeries.getStates().forEachOrdered(entry -> {
            assertTrue(Utils.isAfterOrEqual(entry.timestamp(), now));
            State s = entry.state();
            assertTrue(s instanceof QuantityType<?>);
            assertEquals("kW", ((QuantityType<?>) s).getUnit().toString());
        });

        TimeSeries energySeries = fo.getEnergyTimeSeries(QueryMode.AVERAGE);
        assertEquals(25, energySeries.size());
        energySeries.getStates().forEachOrdered(entry -> {
            assertTrue(Utils.isAfterOrEqual(entry.timestamp(), now));
            State s = entry.state();
            assertTrue(s instanceof QuantityType<?>);
            assertEquals("kWh", ((QuantityType<?>) s).getUnit().toString());
        });
    }

    @Test
    void testPowerTimeSeries() {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        ForecastSolarPlaneMock fsPlaneHandler1 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json");
        ForecastSolarPlaneMock fsPlaneHandler2 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane2",
                "src/test/resources/forecastsolar/result.json");

        fsBridgeHandler.updateTimeseries();

        CallbackMock cmSite = (CallbackMock) fsBridgeHandler.getCallback();
        CallbackMock cmPlane1 = (CallbackMock) fsPlaneHandler1.getCallback();
        CallbackMock cmPlane2 = (CallbackMock) fsPlaneHandler2.getCallback();
        assertNotNull(cmSite);
        assertNotNull(cmPlane1);
        assertNotNull(cmPlane2);

        TimeSeries tsSite = cmSite.getTimeSeries("solarforecast:fs-site:bridge:power-estimate");
        TimeSeries tsPlaneOne = cmPlane1.getTimeSeries("test::plane1:power-estimate");
        TimeSeries tsPlaneTwo = cmPlane2.getTimeSeries("test::plane2:power-estimate");

        Iterator<TimeSeries.Entry> siteIter = tsSite.getStates().iterator();
        Iterator<TimeSeries.Entry> plane1Iter = tsPlaneOne.getStates().iterator();
        Iterator<TimeSeries.Entry> plane2Iter = tsPlaneTwo.getStates().iterator();
        while (siteIter.hasNext()) {
            TimeSeries.Entry siteEntry = siteIter.next();
            TimeSeries.Entry plane1Entry = plane1Iter.next();
            TimeSeries.Entry plane2Entry = plane2Iter.next();
            assertEquals("kW", ((QuantityType<?>) siteEntry.state()).getUnit().toString(), "Power Unit");
            assertEquals("kW", ((QuantityType<?>) plane1Entry.state()).getUnit().toString(), "Power Unit");
            assertEquals("kW", ((QuantityType<?>) plane2Entry.state()).getUnit().toString(), "Power Unit");
            assertEquals(((QuantityType<?>) siteEntry.state()).doubleValue(),
                    ((QuantityType<?>) plane1Entry.state()).doubleValue()
                            + ((QuantityType<?>) plane2Entry.state()).doubleValue(),
                    0.1, "Power Value");
        }
    }

    @Test
    void testCommonForecastStartEnd() {
        String fixedInstant = "2022-07-18T15:00:00Z";
        Clock fixedClock = Clock.fixed(Instant.parse(fixedInstant), TEST_ZONE);
        Utils.setClock(fixedClock);

        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        ForecastSolarPlaneMock fsPlaneHandler1 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json");
        ForecastSolarPlaneMock fsPlaneHandler2 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane2",
                "src/test/resources/forecastsolar/resultNextDay.json");

        CallbackMock cmSite = (CallbackMock) fsBridgeHandler.getCallback();
        CallbackMock cmPlane1 = (CallbackMock) fsPlaneHandler1.getCallback();
        CallbackMock cmPlane2 = (CallbackMock) fsPlaneHandler2.getCallback();
        assertNotNull(cmSite);
        assertNotNull(cmPlane1);
        assertNotNull(cmPlane2);

        cmPlane1.waitForStatus(ThingStatus.ONLINE);
        cmPlane2.waitForStatus(ThingStatus.ONLINE);
        cmSite.waitForStatus(ThingStatus.ONLINE);
        // force update of timeseries after both planes are online
        fsBridgeHandler.updateTimeseries();

        TimeSeries tsSite = cmSite.getTimeSeries("solarforecast:fs-site:bridge:power-estimate");
        TimeSeries tsPlaneOne = cmPlane1.getTimeSeries("test::plane1:power-estimate");
        TimeSeries tsPlaneTwo = cmPlane2.getTimeSeries("test::plane2:power-estimate");

        Iterator<TimeSeries.Entry> siteIter = tsSite.getStates().iterator();
        while (siteIter.hasNext()) {
            TimeSeries.Entry siteEntry = siteIter.next();
            TimeSeries.Entry plane1Entry = null;
            Iterator<TimeSeries.Entry> planeIter1 = tsPlaneOne.getStates().iterator();
            while (planeIter1.hasNext()) {
                TimeSeries.Entry e = planeIter1.next();
                if (e.timestamp().equals(siteEntry.timestamp())) {
                    plane1Entry = e;
                    break;
                }
            }
            TimeSeries.Entry plane2Entry = null;
            Iterator<TimeSeries.Entry> planeIter2 = tsPlaneTwo.getStates().iterator();
            while (planeIter2.hasNext()) {
                TimeSeries.Entry e = planeIter2.next();
                if (e.timestamp().equals(siteEntry.timestamp())) {
                    plane2Entry = e;
                    break;
                }
            }
            assertNotNull(plane1Entry);
            assertNotNull(plane2Entry);
            assertEquals("kW", ((QuantityType<?>) plane1Entry.state()).getUnit().toString(), "Power Unit");
            assertEquals("kW", ((QuantityType<?>) plane2Entry.state()).getUnit().toString(), "Power Unit");
            assertEquals("kW", ((QuantityType<?>) siteEntry.state()).getUnit().toString(), "Power Unit");
            assertEquals(
                    ((QuantityType<?>) plane1Entry.state()).doubleValue()
                            + ((QuantityType<?>) plane2Entry.state()).doubleValue(),
                    ((QuantityType<?>) siteEntry.state()).doubleValue(), 0.1, "Power Value");
        }
        // only one day shall be reported which is available in both planes
        LocalDate ld = LocalDate.of(2022, 7, 18);
        assertEquals(ld.atStartOfDay(ZoneId.of("UTC")).toInstant(), tsSite.getBegin().truncatedTo(ChronoUnit.DAYS),
                "TimeSeries start");
        assertEquals(ld.atStartOfDay(ZoneId.of("UTC")).toInstant(), tsSite.getEnd().truncatedTo(ChronoUnit.DAYS),
                "TimeSeries end");
    }

    @Test
    void testActions() {
        String fixedInstant = "2022-07-18T15:00:00Z";
        Clock fixedClock = Clock.fixed(Instant.parse(fixedInstant), TEST_ZONE);
        Utils.setClock(fixedClock);

        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json");
        ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane2",
                "src/test/resources/forecastsolar/resultNextDay.json");
        fsBridgeHandler.updateTimeseries();

        SolarForecastActions sfa = new SolarForecastActions();
        sfa.setThingHandler(fsBridgeHandler);
        // only one day shall be reported which is available in both planes
        LocalDate ld = LocalDate.of(2022, 7, 18);
        assertEquals(ld.atStartOfDay(ZoneId.of("UTC")).toInstant(), sfa.getForecastBegin().truncatedTo(ChronoUnit.DAYS),
                "TimeSeries start");
        assertEquals(ld.atStartOfDay(ZoneId.of("UTC")).toInstant(), sfa.getForecastEnd().truncatedTo(ChronoUnit.DAYS),
                "TimeSeries end");
    }

    @Test
    void testEnergyTimeSeries() {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        ForecastSolarPlaneMock fsPlaneHandler1 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json");
        ForecastSolarPlaneMock fsPlaneHandler2 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane2",
                "src/test/resources/forecastsolar/result.json");

        fsBridgeHandler.updateTimeseries();

        CallbackMock cmSite = (CallbackMock) fsBridgeHandler.getCallback();
        CallbackMock cmPlane1 = (CallbackMock) fsPlaneHandler1.getCallback();
        CallbackMock cmPlane2 = (CallbackMock) fsPlaneHandler2.getCallback();
        assertNotNull(cmSite);
        assertNotNull(cmPlane1);
        assertNotNull(cmPlane2);

        TimeSeries tsSite = cmSite.getTimeSeries("solarforecast:fs-site:bridge:energy-estimate");
        TimeSeries tsPlaneOne = cmPlane1.getTimeSeries("test::plane1:energy-estimate");
        TimeSeries tsPlaneTwo = cmPlane2.getTimeSeries("test::plane2:energy-estimate");

        Iterator<TimeSeries.Entry> siteIter = tsSite.getStates().iterator();
        Iterator<TimeSeries.Entry> plane1Iter = tsPlaneOne.getStates().iterator();
        Iterator<TimeSeries.Entry> plane2Iter = tsPlaneTwo.getStates().iterator();
        while (siteIter.hasNext()) {
            TimeSeries.Entry siteEntry = siteIter.next();
            TimeSeries.Entry plane1Entry = plane1Iter.next();
            TimeSeries.Entry plane2Entry = plane2Iter.next();
            assertEquals("kWh", ((QuantityType<?>) siteEntry.state()).getUnit().toString(), "Energy Unit");
            assertEquals("kWh", ((QuantityType<?>) plane1Entry.state()).getUnit().toString(), "Energy Unit");
            assertEquals("kWh", ((QuantityType<?>) plane2Entry.state()).getUnit().toString(), "Energy Unit");
            assertEquals(((QuantityType<?>) siteEntry.state()).doubleValue(),
                    ((QuantityType<?>) plane1Entry.state()).doubleValue()
                            + ((QuantityType<?>) plane2Entry.state()).doubleValue(),
                    0.1, "Energy Value");
        }
    }

    @Test
    void testBaseUrl() {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        String url = fsBridgeHandler.getBaseUrl();
        assertEquals("https://api.forecast.solar/estimate/1/2/", url, "Base URL");
        assertEquals("https://api.forecast.solar/estimate/1/2/", Utils.redactUrlForLog(url), "Base URL");

        Configuration config = new Configuration();
        config.put("apiKey", "xyz");
        newSiteConfig(fsBridgeHandler, config);
        url = fsBridgeHandler.getBaseUrl();
        assertEquals("https://api.forecast.solar/xyz/estimate/1/2/", fsBridgeHandler.getBaseUrl(), "Base URL");
        assertEquals("https://api.forecast.solar/****/estimate/1/2/", Utils.redactUrlForLog(url), "Base URL");

        config.put("location", "1.234,9.876");
        newSiteConfig(fsBridgeHandler, config);
        url = fsBridgeHandler.getBaseUrl();
        assertEquals("https://api.forecast.solar/xyz/estimate/1.234/9.876/", fsBridgeHandler.getBaseUrl(), "Base URL");
        assertEquals("https://api.forecast.solar/****/estimate/1.234/9.876/", Utils.redactUrlForLog(url), "Base URL");
    }

    @Test
    void testFullUrl() {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();

        Configuration siteConfig = new Configuration();
        siteConfig.put("location", "1.234,9.876");
        siteConfig.put("apiKey", "xyz");
        newSiteConfig(fsBridgeHandler, siteConfig);

        ForecastSolarPlaneMock fsPlaneHandler1 = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json");
        Configuration planeConfig = new Configuration();
        planeConfig.put("declination", "45");
        planeConfig.put("azimuth", "-10");
        planeConfig.put("kwp", "5.5");
        planeConfig.put("dampAM", "0.5");
        planeConfig.put("dampPM", "0.3");
        newPlaneConfig(fsPlaneHandler1, planeConfig);
        assertEquals("https://api.forecast.solar/xyz/estimate/1.234/9.876/45/-10/5.5?damping=0.5,0.3&full=1",
                fsPlaneHandler1.getURL(), "Full URL");

        siteConfig.put("inverterKwp", "0.8");
        newSiteConfig(fsBridgeHandler, siteConfig);
        assertEquals(
                "https://api.forecast.solar/xyz/estimate/1.234/9.876/45/-10/5.5?damping=0.5,0.3&inverter=0.8&full=1",
                fsPlaneHandler1.getURL(), "Full URL");

        planeConfig.put("horizon", "0,0,0,0,0,0,10,20,20,20,20,20");
        newPlaneConfig(fsPlaneHandler1, planeConfig);
        assertEquals(
                "https://api.forecast.solar/xyz/estimate/1.234/9.876/45/-10/5.5?damping=0.5,0.3&horizon=0,0,0,0,0,0,10,20,20,20,20,20&inverter=0.8&full=1",
                fsPlaneHandler1.getURL(), "Full URL");
    }

    @Test
    void testForecastResetOnPlaneConfigChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        ForecastSolarObject oldForecast = fsPlaneHandler.getForecast();
        assertFalse(oldForecast.isExpired(), "Forecast valid before config change");
        httpOkResponse(httpMock, "src/test/resources/forecastsolar/result.json");

        Configuration planeConfig = new Configuration();
        planeConfig.put("declination", "30");
        planeConfig.put("azimuth", "-90");
        planeConfig.put("kwp", "5");
        newPlaneConfig(fsPlaneHandler, planeConfig);
        String newUrl = fsPlaneHandler.getURL();
        assertTrue(newUrl.contains("/30/-90/5.0?"), "URL with new plane config");

        verify(httpMock, timeout(10000)).newRequest(newUrl);
        assertTrue(waitForNewForecast(fsPlaneHandler, oldForecast), "Forecast fetched with new plane config");
        waitForScheduler(fsBridgeHandler);
        verify(httpMock, times(1)).newRequest(anyString());
    }

    @Test
    void testForecastResetOnSiteConfigChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        ForecastSolarObject oldForecast = fsPlaneHandler.getForecast();
        assertFalse(oldForecast.isExpired(), "Forecast valid before config change");
        httpOkResponse(httpMock, "src/test/resources/forecastsolar/result.json");

        Configuration siteConfig = new Configuration();
        siteConfig.put("location", "1.234,9.876");
        newSiteConfig(fsBridgeHandler, siteConfig);
        String newUrl = fsPlaneHandler.getURL();
        assertTrue(newUrl.startsWith("https://api.forecast.solar/estimate/1.234/9.876/"), "URL with new site config");

        verify(httpMock, timeout(10000)).newRequest(newUrl);
        assertTrue(waitForNewForecast(fsPlaneHandler, oldForecast), "Forecast fetched with new site config");
        waitForScheduler(fsBridgeHandler);
        verify(httpMock, times(1)).newRequest(anyString());
    }

    @Test
    void testNoResetOnPlaneReinitWithoutConfigChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        ForecastSolarObject forecast = fsPlaneHandler.getForecast();

        // Thing update without configuration change, e.g. a new label
        fsPlaneHandler.getThing().setLabel("renamed plane");
        fsPlaneHandler.dispose();
        fsPlaneHandler.initialize();
        waitForScheduler(fsBridgeHandler);

        assertSame(forecast, fsPlaneHandler.getForecast(), "Forecast kept");
        verify(httpMock, never()).newRequest(anyString());
    }

    @Test
    void testNoResetOnSiteReinitWithoutConfigChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        ForecastSolarObject forecast = fsPlaneHandler.getForecast();

        // Thing update without configuration change, e.g. a new label
        fsBridgeHandler.getThing().setLabel("renamed site");
        fsBridgeHandler.dispose();
        fsBridgeHandler.initialize();
        waitForScheduler(fsBridgeHandler);

        assertSame(forecast, fsPlaneHandler.getForecast(), "Forecast kept");
        verify(httpMock, never()).newRequest(anyString());
    }

    @Test
    void testCalmDownClearedOnApiKeyChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        ForecastSolarObject oldForecast = fsPlaneHandler.getForecast();
        httpOkResponse(httpMock, "src/test/resources/forecastsolar/result.json");
        // previous key ran into a 429 cooldown
        fsBridgeHandler.getSequentialScheduler().submit(fsBridgeHandler::calmDown).get(10, TimeUnit.SECONDS);

        Configuration siteConfig = new Configuration(fsBridgeHandler.getThing().getConfiguration().getProperties());
        siteConfig.put("apiKey", "newkey");
        newSiteConfig(fsBridgeHandler, siteConfig);
        String newUrl = fsPlaneHandler.getURL();
        assertTrue(newUrl.startsWith("https://api.forecast.solar/newkey/estimate/"), "URL with new API key");

        verify(httpMock, timeout(10000)).newRequest(newUrl);
        assertTrue(waitForNewForecast(fsPlaneHandler, oldForecast), "Forecast fetched with new API key");
    }

    @Test
    void testCalmDownKeptOnOtherSiteConfigChange() throws Exception {
        ForecastSolarBridgeMock fsBridgeHandler = ForecastSolarMockFactory.createBridgeHandler();
        HttpClient httpMock = mock(HttpClient.class);
        ForecastSolarPlaneMock fsPlaneHandler = ForecastSolarMockFactory.createPlaneHandler(fsBridgeHandler, "plane1",
                "src/test/resources/forecastsolar/result.json", httpMock);
        httpOkResponse(httpMock, "src/test/resources/forecastsolar/result.json");
        fsBridgeHandler.getSequentialScheduler().submit(fsBridgeHandler::calmDown).get(10, TimeUnit.SECONDS);

        Configuration siteConfig = new Configuration(fsBridgeHandler.getThing().getConfiguration().getProperties());
        siteConfig.put("location", "1.234,9.876");
        newSiteConfig(fsBridgeHandler, siteConfig);
        waitForScheduler(fsBridgeHandler);

        assertTrue(fsPlaneHandler.getForecast().isExpired(), "Forecast discarded on site config change");
        verify(httpMock, never()).newRequest(anyString());
    }

    private void httpOkResponse(HttpClient httpMock, String file) throws Exception {
        Request request = mock(Request.class);
        when(httpMock.newRequest(anyString())).thenReturn(request);
        when(request.timeout(anyLong(), any(TimeUnit.class))).thenReturn(request);
        ContentResponse response = mock(ContentResponse.class);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(HttpStatus.OK_200);
        when(response.getContentAsString()).thenReturn(FileReader.readFileInString(file));
    }

    private void waitForScheduler(ForecastSolarBridgeMock handler) throws Exception {
        // all tasks queued before are done once this one ran on the sequential scheduler
        handler.getSequentialScheduler().submit(() -> {
        }).get(10, TimeUnit.SECONDS);
    }

    private boolean waitForNewForecast(ForecastSolarPlaneMock handler, ForecastSolarObject oldForecast) {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            ForecastSolarObject current = handler.getForecast();
            if (!current.equals(oldForecast) && !current.isExpired()) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private void newSiteConfig(ForecastSolarBridgeMock handler, Configuration config) {
        handler.updateConfiguration(config);
        handler.dispose();
        handler.initialize();
        // no need to wait for states as URL is built during initialize
    }

    private void newPlaneConfig(ForecastSolarPlaneMock handler, Configuration config) {
        handler.updateConfiguration(config);
        handler.dispose();
        handler.initialize();
        // no need to wait for states as URL is built during initialize
    }
}
