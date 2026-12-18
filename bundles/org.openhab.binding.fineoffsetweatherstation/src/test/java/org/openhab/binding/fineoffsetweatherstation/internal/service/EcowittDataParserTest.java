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
package org.openhab.binding.fineoffsetweatherstation.internal.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.assertj.core.api.Assertions;
import org.assertj.core.groups.Tuple;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Sensor;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SystemInfo;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.types.util.UnitUtils;

/**
 * Tests the {@link EcowittDataParser} against payloads captured from a real gateway (GW1200A, firmware V1.4.7).
 *
 * @author Andreas Berger - Initial contribution
 * @author Giovanni Fabiani - Add support for WS85 sensor
 */
@NonNullByDefault
class EcowittDataParserTest {

    private final EcowittDataParser parser = new EcowittDataParser();

    @Test
    void testLiveData() {
        List<MeasuredValue> data = parser.parseLiveData(resource("livedata_celsius.json"));
        Assertions.assertThat(data)
                .extracting(MeasuredValue::getChannelId, measuredValue -> measuredValue.getState().toString())
                .containsExactly(new Tuple("temperature-outdoor", "21.4 °C"), new Tuple("humidity-outdoor", "41 %"),
                        new Tuple("temperature-feels-like", "21.4 °C"),
                        new Tuple("vapor-pressure-deficit", "1.504 kPa"), new Tuple("temperature-dew-point", "7.6 °C"),
                        new Tuple("speed-wind", "0 m/s"), new Tuple("speed-gust", "0 m/s"),
                        new Tuple("wind-max-day", "0.6 m/s"),
                        // 0x15 is reported in W/m², so it is routed to the solar-radiation channel, not illumination
                        new Tuple("irradiation-solar", "365.66 W/m²"), new Tuple("uv-index", "3"),
                        new Tuple("direction-wind", "29 °"), new Tuple("direction-wind-avg-10min", "23 °"),
                        new Tuple("rain-event", "0 mm"), new Tuple("rain-rate", "0 mm/h"),
                        new Tuple("rain-24-hours", "0 mm"), new Tuple("rain-day", "0 mm"),
                        new Tuple("rain-week", "0 mm"), new Tuple("rain-month", "0 mm"), new Tuple("rain-year", "0 mm"),
                        new Tuple("piezo-rain-state", "OFF"), new Tuple("piezo-rain-event", "0 mm"),
                        new Tuple("piezo-rain-rate", "0 mm/h"), new Tuple("piezo-rain-24-hours", "0 mm"),
                        new Tuple("piezo-rain-day", "0 mm"), new Tuple("piezo-rain-week", "0 mm"),
                        new Tuple("piezo-rain-month", "0 mm"), new Tuple("piezo-rain-year", "0 mm"),
                        new Tuple("temperature-indoor", "22.3 °C"), new Tuple("humidity-indoor", "49 %"),
                        new Tuple("pressure-absolute", "1003.8 hPa"), new Tuple("pressure-relative", "1003.8 hPa"),
                        new Tuple("free-heap-size", "107152 B"), new Tuple("uptime", "6311 s"));
    }

    @Test
    void testUnitsAreNormalizedToCanonical() {
        // the same gateway configured to imperial units must yield the same canonical channel states
        Map<String, String> states = stateByChannel(parser.parseLiveData(resource("livedata_fahrenheit.json")));
        Assertions.assertThat(states).containsEntry("temperature-outdoor", "20 °C") // 68 °F
                .containsEntry("temperature-dew-point", "9.7222 °C") // 49.5 °F
                .containsEntry("wind-max-day", "0.2682 m/s") // 0.6 mph
                .containsEntry("pressure-absolute", "1003.7254 hPa") // 29.64 inHg
                .containsEntry("piezo-rain-state", "ON") // srain_piezo = 1
                .containsEntry("vapor-pressure-deficit", "1.153 kPa") // kept in kPa
                .containsEntry("irradiation-solar", "461.08 W/m²");
    }

    @Test
    void testLightUnitRouting() {
        // depending on the gateway's light-unit setting, 0x15 is an illuminance (lux/kLux) or an irradiance (W/m²);
        // each is routed to the matching channel and normalized to its canonical unit, never cross-converted
        Assertions
                .assertThat(stateByChannel(
                        parser.parseLiveData("{\"common_list\":[{\"id\":\"0x15\",\"val\":\"12.3 Klux\"}]}")))
                .containsEntry("illumination", "12300 lx"); // kLux -> canonical lux
        Assertions
                .assertThat(stateByChannel(
                        parser.parseLiveData("{\"common_list\":[{\"id\":\"0x15\",\"val\":\"365.66 W/m2\"}]}")))
                .containsEntry("irradiation-solar", "365.66 W/m²"); // W/m² -> dedicated solar-radiation channel
    }

    @Test
    void testBlackGlobeSensor() {
        // the WN38 black globe sensor reports its black globe (0xA1) and wet bulb globe (0xA2) temperatures in the
        // common_list group; both must be routed to their dedicated temperature channels and normalized to °C
        Assertions
                .assertThat(stateByChannel(parser.parseLiveData(
                        "{\"common_list\":[{\"id\":\"0xA1\",\"val\":\"104.4\",\"unit\":\"F\",\"battery\":\"5\"},"
                                + "{\"id\":\"0xA2\",\"val\":\"84.6\",\"unit\":\"F\"}]}")))
                .containsEntry("temperature-black-globe", "40.2222 °C") // 104.4 °F
                .containsEntry("temperature-wet-bulb-globe", "29.2222 °C"); // 84.6 °F
    }

    @Test
    void testLightning() {
        // the WH57 lightning sensor reports its values in the field-keyed "lightning" group; the distance is given in
        // miles when the gateway is set to imperial units and must be normalized to its canonical km
        Map<String, String> states = stateByChannel(
                parser.parseLiveData("{\"lightning\":[{\"distance\":\"7.4 mi\",\"date\":\"2026-06-11T23:10:31\","
                        + "\"timestamp\":\"06/11/2026 23:10:31\",\"count\":\"0\",\"battery\":\"5\"}]}"));
        // the API reports local time without a zone offset, so the expected value is anchored to the test's zone
        String expectedTime = new DateTimeType(
                LocalDateTime.parse("2026-06-11T23:10:31").atZone(ZoneId.systemDefault())).toString();
        Assertions.assertThat(states).containsEntry("lightning-distance", "11.9091 km") // 7.4 mi
                .containsEntry("lightning-counter", "0").containsEntry("lightning-time", expectedTime);
    }

    @Test
    void testRegisteredSensors() {
        Map<SensorGatewayBinding, SensorDevice> sensors = Objects
                .requireNonNull(parser.parseSensors(List.of(resource("sensors_page1.json")), false));
        // the disabled WH34 slot (id FFFFFFFE, idst 0) must be skipped
        Assertions.assertThat(sensors.values())
                .extracting(device -> device.getSensorGatewayBinding().getSensor().name(), SensorDevice::getId,
                        SensorDevice::getSignal, device -> device.getBatteryStatus().isLow())
                .containsExactlyInAnyOrder(new Tuple("WS85", 0x2C75, 4, false), new Tuple("WH65", 0x2B, 4, false),
                        new Tuple("WH25", 0xB9, 4, true));
    }

    @Test
    void testVoltageSensorBatteryReportedAsLevel() {
        // unlike the binary protocol, where the WH51 battery field is a raw voltage (val * 0.1 V), the Ecowitt HTTP
        // API reports it already as a 0-5 level (5 = full). It must therefore not be misread as 0.5 V and flagged low.
        Map<SensorGatewayBinding, SensorDevice> sensors = Objects.requireNonNull(parser.parseSensors(List.of(
                "[{\"img\":\"wh51\","
                        + "\"type\":\"14\",\"name\":\"Soil moisture CH1\",\"id\":\"FBF08\",\"batt\":\"5\",\"rssi\":\"-85\","
                        + "\"signal\":\"4\",\"idst\":\"1\"}]",
                "[{\"img\":\"wh85\","
                        + "\"type\":\"49\",\"name\":\"Wind & Rain\",\"id\":\"2C75\",\"batt\":\"5\",\"rssi\":\"-85\","
                        + "\"signal\":\"4\",\"idst\":\"1\"}]"),
                false));
        Assertions.assertThat(sensors.values())
                .extracting(device -> device.getSensorGatewayBinding().getSensor().name(),
                        device -> device.getBatteryStatus().isLow(), device -> device.getBatteryStatus().getLevel())
                .containsExactly(new Tuple("WH51", false, 5), new Tuple("WS85", false, 5));
    }

    @Test
    void testSystemInfo() {
        @Nullable
        SystemInfo systemInfo = parser.parseSystemInfo(resource("device_info.json"));
        Assertions.assertThat(systemInfo).isNotNull();
        Assertions.assertThat(systemInfo.getFrequency()).isEqualTo(868);
        Assertions.assertThat(systemInfo.isDst()).isTrue();
        Assertions.assertThat(systemInfo.isUseWh24()).isFalse();
        Assertions.assertThat(systemInfo.getDateTime().toString()).isEqualTo("2026-06-09T17:46");
    }

    @Test
    void testVersion() {
        String version = resource("version.json");
        Assertions.assertThat(parser.parseFirmwareVersion(version)).isEqualTo("GW1200A_V1.4.7");
        Assertions.assertThat(parser.parseSensorPageCount(version)).isEqualTo(4);
        Assertions.assertThat(parser.isEcowittPlatform(version)).isTrue();
    }

    @Test
    void httpMeasurandsCarrySensorTag() {
        // ch_soil uses CHANNEL keying: each element has a "channel" field and the field name "humidity" holds the value
        // common_list uses CODE keying: each element has "id" and "val" (plus optional "unit")
        String json = "{\"ch_soil\":[{\"channel\":\"1\",\"humidity\":\"50\"}],"
                + "\"common_list\":[{\"id\":\"0x02\",\"val\":\"21.0\",\"unit\":\"C\"}]}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(data).filteredOn(value -> "moisture-soil-channel-1".equals(value.getChannelId()))
                .singleElement().satisfies(value -> Assertions.assertThat(value.getSensor()).isEqualTo(Sensor.WH51));
        Assertions.assertThat(data).filteredOn(value -> "temperature-outdoor".equals(value.getChannelId()))
                .singleElement().satisfies(value -> Assertions.assertThat(value.getSensor()).isNull());
    }

    @Test
    void unparseableLiveDataIsReportedAsNull() {
        // an empty list would count as a successful poll and age out every channel
        Assertions.assertThat(parser.parseLiveData("<html>busy</html>")).isNull();
        Assertions.assertThat(parser.parseLiveData("[]")).isNull();
    }

    @Test
    void malformedLiveDataEntriesAreSkipped() {
        String json = "{\"common_list\":[\"oops\",{\"id\":\"0x02\",\"val\":null},{\"id\":\"0x02\",\"val\":\"21.0\","
                + "\"unit\":null}]}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(data).extracting(MeasuredValue::getChannelId).containsExactly("temperature-outdoor");
    }

    @Test
    void unparseableSensorPageIsReportedAsNull() {
        // its sensors would otherwise look unpaired
        Assertions.assertThat(parser.parseSensors(List.of(resource("sensors_page1.json"), "busy"), false)).isNull();
        // an entry that cannot be read may be one of the paired sensors, too
        Assertions.assertThat(parser.parseSensors(List.of("[\"oops\", 1]"), false)).isNull();
        Assertions.assertThat(parser.parseSensors(List.of("[null]"), false)).isNull();
        Assertions.assertThat(parser.parseSensors(
                List.of("[{\"type\":\"14\",\"id\":\"FBF08\",\"signal\":\"4\",\"idst\":\"1\"},{\"id\":\"FBF09\"}]"),
                false)).isNull();
        Assertions
                .assertThat(parser.parseSensors(
                        List.of("[{\"type\":\"14\",\"id\":\"not-hex\",\"signal\":\"4\",\"idst\":\"1\"}]"), false))
                .isNull();
        // a sensor type the binding does not know is no reason to distrust the page
        Assertions.assertThat(parser.parseSensors(List.of(
                "[{\"type\":\"14\",\"id\":\"FBF08\",\"signal\":\"4\",\"idst\":\"1\"},{\"type\":\"250\",\"id\":\"1\"}]"),
                false)).containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
    }

    @Test
    void co2GroupUnitAppliesToTheTemperatureOnly() {
        // from the HTTP API specification: the "unit" field describes "temp", the other values carry their own units
        String json = "{\"co2\":{\"temp\":\"75.2\",\"unit\":\"F\",\"humidity\":\"50%\",\"PM25\":\"13.0\","
                + "\"PM25_24H\":\"16.4\",\"PM10\":\"13.9\",\"PM1\":\"11.5\",\"CO2\":\"880\",\"CO2_24H\":\"656\",\"battery\":\"6\"}}";
        Assertions.assertThat(stateByChannel(parser.parseLiveData(json)))
                .containsEntry("sensor-co2-temperature", "24 °C").containsEntry("sensor-co2-humidity", "50 %")
                .containsEntry("sensor-co2-pm25", "13 µg/m³")
                .containsEntry("sensor-co2-pm25-24-hour-average", "16.4 µg/m³")
                .containsEntry("sensor-co2-pm10", "13.9 µg/m³").containsEntry("sensor-co2-co2", "880 ppm")
                .containsEntry("sensor-co2-co2-24-hour-average", "656 ppm")
                .containsEntry("sensor-co2-wh46-battery-level", "100");
    }

    @Test
    void liquidDepthSensorsAreMapped() {
        String json = "{\"ch_lds\":[{\"channel\":\"2\",\"name\":\"\",\"unit\":\"mm\",\"battery\":\"5\","
                + "\"voltage\":\"1.50\",\"air\":\"3044 mm\",\"depth\":\"955 mm\"}]}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(stateByChannel(data)).containsEntry("air-distance-lds-channel-2", "3044 mm")
                .containsEntry("liquid-depth-lds-channel-2", "955 mm");
        Assertions.assertThat(data).extracting(MeasuredValue::getSensor).containsOnly(Sensor.WH54);
    }

    @Test
    void unitsAreMatchedRegardlessOfCase() {
        // the HTTP API specification shows "w/m2"
        Assertions.assertThat(stateByChannel(parser.parseLiveData(
                "{\"common_list\":[{\"id\":\"0x15\",\"val\":\"365.66 w/m2\"},{\"id\":\"0x0B\",\"val\":\"2.0 KN\"}]}")))
                .containsEntry("irradiation-solar", "365.66 W/m²").containsEntry("speed-wind", "1.0289 m/s");
    }

    @Test
    void freeHeapIsReadFromTheDebugGroup() {
        Assertions
                .assertThat(
                        stateByChannel(parser.parseLiveData("{\"debug\":[{\"heap\":\"91272\",\"runtime\":\"3323\"}]}")))
                .containsEntry("free-heap-size", "91272 B");
    }

    @Test
    void rainGainIsNotReportedAsRainfall() {
        Assertions.assertThat(stateByChannel(parser.parseLiveData("{\"rain\":[{\"id\":\"0x0F\",\"val\":\"1.00\"}]}")))
                .containsExactly(Map.entry("rain-gain", "1.00"));
    }

    @Test
    void batteryWithoutDataAndUnpairedSlotsAreHandled() {
        // "batt": "9" marks a sensor without data; id "0" an unpaired slot (both from the specification's example)
        Map<SensorGatewayBinding, SensorDevice> sensors = Objects.requireNonNull(parser.parseSensors(List
                .of("[{\"img\":\"wh51\",\"type\":\"14\",\"name\":\"Soil moisture CH1\",\"id\":\"FBF08\",\"batt\":\"9\","
                        + "\"rssi\":\"--\",\"signal\":\"0\",\"idst\":\"1\"},"
                        + "{\"img\":\"wh51\",\"type\":\"15\",\"name\":\"Soil moisture CH2\",\"id\":\"0\",\"batt\":\"3\","
                        + "\"rssi\":\"--\",\"signal\":\"0\",\"idst\":\"1\"}]"),
                false));
        Assertions.assertThat(sensors).containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
        SensorDevice device = Objects.requireNonNull(sensors.get(SensorGatewayBinding.WH51_CH1));
        Assertions.assertThat(device.getBatteryStatus().isKnown()).isFalse();
        Assertions.assertThat(device.getBatteryStatus().getPercentage()).isNull();
    }

    @Test
    void sensorPagesDefaultToTwo() {
        // the specification's get_version example has no "sensorid_page", but get_sensors_info has two pages
        Assertions
                .assertThat(parser.parseSensorPageCount(
                        "{\"version\":\"Version: GW2000B_V2.1.4\",\"newVersion\":\"1\",\"platform\":\"ecowitt\"}"))
                .isEqualTo(2);
    }

    @Test
    void missingOrNonNumericBatteryIsUnknown() {
        Map<SensorGatewayBinding, SensorDevice> sensors = Objects
                .requireNonNull(parser.parseSensors(
                        List.of("[{\"type\":\"14\",\"id\":\"FBF08\",\"batt\":\"--\",\"signal\":\"4\",\"idst\":\"1\"},"
                                + "{\"type\":\"15\",\"id\":\"FBF09\",\"signal\":\"4\",\"idst\":\"1\"},"
                                + "{\"type\":\"6\",\"id\":\"FBF0A\",\"batt\":\"9\",\"signal\":\"4\",\"idst\":\"1\"}]"),
                        false));
        // a low battery must not be reported for a sensor without battery data, whatever its battery type
        Assertions.assertThat(sensors).hasSize(3);
        for (SensorDevice device : sensors.values()) {
            Assertions.assertThat(device.getBatteryStatus().isKnown()).isFalse();
            Assertions.assertThat(device.getBatteryStatus().isLow()).isFalse();
        }
    }

    @Test
    void outdoorUnitIsNotGuessedWithoutSystemInfo() {
        // index 0 is a WH24 or a WH65, depending on the gateway's settings
        String page = "[{\"type\":\"0\",\"id\":\"C2\",\"batt\":\"0\",\"signal\":\"4\",\"idst\":\"1\"}]";
        Assertions.assertThat(parser.parseSensors(List.of(page), null)).isNull();
        Assertions.assertThat(parser.parseSensors(List.of(page), true)).containsOnlyKeys(SensorGatewayBinding.WH24);
        // without an outdoor unit the setting does not matter
        Assertions.assertThat(parser.parseSensors(
                List.of("[{\"type\":\"14\",\"id\":\"FBF08\",\"batt\":\"5\",\"signal\":\"4\",\"idst\":\"1\"}]"), null))
                .containsOnlyKeys(SensorGatewayBinding.WH51_CH1);
    }

    @Test
    void co2ValuesWithoutPm1BelongToTheWh45() {
        // only the WH46 measures PM1; a WH45's values go to its sensor Thing, its battery comes with the sensor list
        String json = "{\"co2\":{\"temp\":\"22.0\",\"unit\":\"C\",\"humidity\":\"50%\",\"PM25\":\"13.0\","
                + "\"CO2\":\"880\",\"battery\":\"5\"}}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(data).extracting(MeasuredValue::getChannelId)
                .doesNotContain("sensor-co2-wh46-battery-level");
        Assertions.assertThat(data).isNotEmpty().extracting(MeasuredValue::getSensor).containsOnly(Sensor.WH45);
    }

    @Test
    void co2ValuesWithPm4OnlyBelongToTheWh46() {
        String json = "{\"co2\":{\"temp\":\"22.0\",\"unit\":\"C\",\"PM4\":\"13.6\",\"CO2\":\"880\","
                + "\"battery\":\"5\"}}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(data).extracting(MeasuredValue::getChannelId).contains("sensor-co2-wh46-battery-level");
        Assertions.assertThat(data).extracting(MeasuredValue::getSensor).doesNotContain(Sensor.WH45);
    }

    @Test
    void airQualityIndexesAreMapped() {
        String json = "{\"co2\":{\"PM1\":\"11.5\",\"PM25_RealAQI\":\"53\",\"PM25_24HAQI\":\"60\",\"PM10_RealAQI\":\"13\","
                + "\"PM1_24HAQI\":\"52\",\"PM4_RealAQI\":\"54\"},"
                + "\"ch_pm25\":[{\"channel\":\"1\",\"PM25\":\"6.0\",\"PM25_RealAQI\":\"25\",\"PM25_24HAQI\":\"21\"}]}";
        Assertions.assertThat(stateByChannel(parser.parseLiveData(json))).containsEntry("sensor-co2-pm25-aqi", "53")
                .containsEntry("sensor-co2-pm25-24-hour-aqi", "60").containsEntry("sensor-co2-pm10-aqi", "13")
                .containsEntry("sensor-co2-pm1-24-hour-aqi", "52").containsEntry("sensor-co2-pm4-aqi", "54")
                .containsEntry("air-quality-index-channel-1", "25")
                .containsEntry("air-quality-24-hour-index-channel-1", "21");
    }

    @Test
    void indoorValuesInCommonListAndUptimeAreMapped() {
        // the specification lists the indoor values as common_list ids, too
        String json = "{\"common_list\":[{\"id\":\"0x01\",\"val\":\"21.5\",\"unit\":\"C\"},"
                + "{\"id\":\"0x06\",\"val\":\"45%\"},{\"id\":\"0x08\",\"val\":\"1003.8 hPa\"},"
                + "{\"id\":\"0x09\",\"val\":\"1013.2 hPa\"}],"
                + "\"debug\":[{\"heap\":\"91272\",\"runtime\":\"3323\",\"usr_interval\":\"60\"}]}";
        Assertions.assertThat(stateByChannel(parser.parseLiveData(json))).containsEntry("temperature-indoor", "21.5 °C")
                .containsEntry("humidity-indoor", "45 %").containsEntry("pressure-absolute", "1003.8 hPa")
                .containsEntry("pressure-relative", "1013.2 hPa").containsEntry("uptime", "3323 s");
    }

    @Test
    void soilEcSensorsAreMappedOntoTheSoilChannels() {
        // a WH52 as reported by a GW3000 (github.com/alexlenk/ecowitt_local issue 279); get_sensors_info lists it as
        // a WH51, so its values go to the WH51 sensor Thing of the same channel
        String json = "{\"ch_ec\":[{\"channel\":\"3\",\"name\":\"Bed\",\"battery\":\"5\",\"voltage\":\"1.74\","
                + "\"humidity\":\"54%\",\"temp\":\"13.8\",\"unit\":\"C\",\"ec\":\"60 uS/cm\"}]}";
        List<MeasuredValue> data = parser.parseLiveData(json);
        Assertions.assertThat(stateByChannel(data)).containsEntry("moisture-soil-channel-3", "54 %")
                .containsEntry("temperature-soil-channel-3", "13.8 °C")
                .containsEntry("ec-soil-channel-3", "60 \u03BCS/cm");
        Assertions.assertThat(data).extracting(MeasuredValue::getSensor).containsOnly(Sensor.WH51);
        Assertions.assertThat(parser.parseSensorNames(json)).containsEntry(SensorGatewayBinding.WH51_CH3, "Bed");
        // the channel type's unit hint must be parseable, whichever character is used for micro
        Assertions.assertThat(UnitUtils.parseUnit("\u00B5S/cm")).isNotNull();
        Assertions.assertThat(UnitUtils.parseUnit("\u03BCS/cm")).isNotNull();
        Assertions.assertThat(stateByChannel(parser.parseLiveData(json.replace("60 uS/cm", "0.06 mS/cm"))))
                .containsEntry("ec-soil-channel-3", "60 \u03BCS/cm");
    }

    @Test
    void sensorNamesAreReadFromTheLiveData() {
        String json = "{\"ch_soil\":[{\"channel\":\"1\",\"name\":\"Planter\",\"humidity\":\"40%\"},"
                + "{\"channel\":\"2\",\"name\":\"\",\"humidity\":\"0%\"}],"
                + "\"ch_aisle\":[{\"channel\":\"3\",\"name\":\" Greenhouse \",\"temp\":\"20.0\"}]}";
        Assertions.assertThat(parser.parseSensorNames(json)).containsOnly(
                Map.entry(SensorGatewayBinding.WH51_CH1, "Planter"),
                Map.entry(SensorGatewayBinding.WH31_CH3, "Greenhouse"));
    }

    private static Map<String, String> stateByChannel(@Nullable List<MeasuredValue> values) {
        return Objects.requireNonNull(values).stream()
                .collect(java.util.stream.Collectors.toMap(MeasuredValue::getChannelId, v -> v.getState().toString()));
    }

    private static String resource(String name) {
        try (InputStream in = EcowittDataParserTest.class.getResourceAsStream("/http/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource /http/" + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
