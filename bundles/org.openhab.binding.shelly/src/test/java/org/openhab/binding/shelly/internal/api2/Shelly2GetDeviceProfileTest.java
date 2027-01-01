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
package org.openhab.binding.shelly.internal.api2;

import static org.hamcrest.CoreMatchers.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.openhab.binding.shelly.internal.ShellyBindingConstants.CHANNEL_GROUP_METER;
import static org.openhab.binding.shelly.internal.ShellyDevices.*;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_CYCLE;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_DETACHED;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_DIM;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_DUAL_DIM;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_EDGE;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_MOMENTARY;
import static org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.SHELLY_BTNT_TOGGLE;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.SHELLYRPC_METHOD_GETCONFIG;
import static org.openhab.binding.shelly.internal.api2.Shelly2ApiJsonDTO.SHELLYRPC_METHOD_PM1_RESETCOUNTERS;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.openhab.binding.shelly.internal.api.ShellyApiException;
import org.openhab.binding.shelly.internal.api.ShellyDeviceProfile;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsDevice;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsDimmer;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellySettingsRoller;
import org.openhab.binding.shelly.internal.api1.Shelly1ApiJsonDTO.ShellyStatusSensor;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2ConfigJsonDTO.Shelly2DeviceConfig.Shelly2GetConfigResult;
import org.openhab.binding.shelly.internal.api2.dto.Shelly2StatusJsonDTO.Shelly2DeviceStatus.Shelly2DeviceStatusResult;
import org.openhab.binding.shelly.internal.api2.dto.ShellyMeterJsonDTO.Shelly2DeviceStatusEmData;
import org.openhab.binding.shelly.internal.config.ShellyApiConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingConfiguration;
import org.openhab.binding.shelly.internal.config.ShellyBindingRuntimeConfig;
import org.openhab.core.net.NetworkAddressChangeListener;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.ThingTypeUID;

import com.google.gson.Gson;

/**
 * Tests for {@link Shelly2ApiClient#getDeviceProfile} and the shared
 * {@link Shelly2ApiClient#initProfile} helper that both the discovery and the thing-handler
 * paths delegate to.
 *
 * <p>
 * The discovery path ({@link Shelly2ApiClient#getDeviceProfile}) is tested directly.
 * The thing-handler path ({@link Shelly2ApiRpc#getDeviceProfile}) shares the same
 * {@code initProfile} logic, so the core profile-population assertions are valid for both.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public class Shelly2GetDeviceProfileTest {

    private static final String LOCAL_IP = "192.168.1.50";
    private static final String DEVICE_IP = "192.168.1.100";

    private ShellyApiConfiguration discoveryConfig() {
        ShellyBindingConfiguration raw = ShellyBindingConfiguration
                .fromProperties(Map.of(ShellyBindingConfiguration.CONFIG_LOCAL_IP, LOCAL_IP));
        ShellyBindingRuntimeConfig bindingConfig = new ShellyBindingRuntimeConfig(raw, 8080, nullNas());
        return new ShellyApiConfiguration(bindingConfig, "test-realm", DEVICE_IP);
    }

    private static NetworkAddressService nullNas() {
        return new NetworkAddressService() {
            @Override
            public @Nullable String getPrimaryIpv4HostAddress() {
                return null;
            }

            @Override
            public @Nullable String getConfiguredBroadcastAddress() {
                return null;
            }

            @Override
            public boolean isUseOnlyOneAddress() {
                return false;
            }

            @Override
            public boolean isUseIPv6() {
                return false;
            }

            @Override
            public void addNetworkAddressChangeListener(NetworkAddressChangeListener listener) {
            }

            @Override
            public void removeNetworkAddressChangeListener(NetworkAddressChangeListener listener) {
            }
        };
    }

    private static Shelly2GetConfigResult parseConfig(Gson gson, String json) {
        return Objects.requireNonNull(gson.fromJson(json, Shelly2GetConfigResult.class));
    }

    /** Minimal valid GetConfig JSON — only the fields that initProfile requires non-null */
    private static Shelly2GetConfigResult minimalConfig(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}}");
    }

    /** GetConfig with one switch:0 relay present */
    private static Shelly2GetConfigResult withSwitch0(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"switch:0\":{\"id\":0,\"in_mode\":\"momentary\"}}");
    }

    /** GetConfig with two switches */
    private static Shelly2GetConfigResult withSwitch01(Gson gson) {
        return parseConfig(gson,
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                        + "\"switch:0\":{\"id\":0,\"in_mode\":\"momentary\"},"
                        + "\"switch:1\":{\"id\":1,\"in_mode\":\"momentary\"}}");
    }

    /** GetConfig with pm1:0 present (Mini PM) */
    private static Shelly2GetConfigResult withPm10(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"pm1:0\":{\"id\":0}}");
    }

    /** GetConfig with em:0 present (Pro 3EM) */
    private static Shelly2GetConfigResult withEm0(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"em:0\":{\"id\":0}}");
    }

    /** GetConfig with em1:0 only — single-clamp device (EM Mini G4) */
    private static Shelly2GetConfigResult withEm10Only(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"em1:0\":{\"id\":0}}");
    }

    /** GetConfig with em1:0 + em1:1 — two-clamp device (Pro EM-50) */
    private static Shelly2GetConfigResult withEm10AndEm11(Gson gson) {
        return parseConfig(gson,
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"em1:0\":{\"id\":0},\"em1:1\":{\"id\":1}}");
    }

    /** GetConfig with em1:0..em1:2 (Pro 3EM in monophase profile — 3 independent clamps) */
    private static Shelly2GetConfigResult withEm10ToEm12(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"em1:0\":{\"id\":0},\"em1:1\":{\"id\":1},\"em1:2\":{\"id\":2}}");
    }

    /** GetConfig with cover:0 (roller device) */
    private static Shelly2GetConfigResult withCover0(Gson gson) {
        // ui_data must be present (even empty) so fillRollerFavorites doesn't NPE on uiData.cover
        // in_mode must be present so mapValue in addRollerSettings doesn't receive null
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{},\"ui_data\":{}}," + "\"wifi\":{},"
                + "\"cover:0\":{\"in_mode\":\"single\",\"invert_directions\":false}}");
    }

    /** GetConfig with cover:0 including safety_switch and obstruction_detection */
    private static Shelly2GetConfigResult withCover0SafetyAndObstruction(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{},\"ui_data\":{}},\"wifi\":{},"
                + "\"cover:0\":{\"in_mode\":\"single\",\"invert_directions\":false,"
                + "\"safety_switch\":{\"enable\":true,\"action\":\"stop\"},"
                + "\"obstruction_detection\":{\"enable\":true,\"action\":\"stop\",\"power_thr\":150,\"holdoff\":2.5}}}");
    }

    /** GetConfig with cb:0 present (Pro CB) */
    private static Shelly2GetConfigResult withCb0(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"cb:0\":{\"id\":0}}");
    }

    private static Shelly2GetConfigResult withCb0AndVoltmeters(Gson gson, int numVoltmeters) {
        StringBuilder json = new StringBuilder(
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},\"cb:0\":{\"id\":0}");
        for (int i = 0; i < numVoltmeters; i++) {
            json.append(",\"voltmeter:").append(i).append("\":{\"id\":").append(i).append("}");
        }
        return parseConfig(gson, json.append("}").toString());
    }

    /** GetConfig with rgbw:0 present (Plus RGBW PM, color-mode "rgbw" profile) */
    private static Shelly2GetConfigResult withRgbw0(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"rgbw:0\":{\"id\":0}}");
    }

    /** GetConfig with rgb:0 present (Plus RGBW PM, color-mode "rgb" profile) */
    private static Shelly2GetConfigResult withRgb0(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"rgb:0\":{\"id\":0}}");
    }

    /** GetConfig with light:0..light:3 present (Plus RGBW PM, "light" profile — 4 independent channels) */
    private static Shelly2GetConfigResult withLight0To3(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"light:0\":{\"id\":0},\"light:1\":{\"id\":1},\"light:2\":{\"id\":2},\"light:3\":{\"id\":3}}");
    }

    /** GetConfig with light:0 (single-channel dimmer, e.g. Plus Dimmer) */
    private static Shelly2GetConfigResult withLight0(Gson gson) {
        return parseConfig(gson,
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"light:0\":{\"id\":0,\"name\":null}}");
    }

    /** GetConfig with light:0 + light:1 (dual-channel dimmer, e.g. Pro Dimmer 2PM) */
    private static Shelly2GetConfigResult withLight01(Gson gson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"light:0\":{\"id\":0,\"name\":null}," + "\"light:1\":{\"id\":1,\"name\":null}}");
    }

    private ShellySettingsDevice deviceInfo() {
        return deviceInfo("SNSW-001P16EU");
    }

    private ShellySettingsDevice deviceInfo(String type) {
        ShellySettingsDevice dev = new ShellySettingsDevice();
        dev.type = type;
        dev.hostname = "shellyplus1pm-aabbcc";
        dev.fw = "1.2.3";
        dev.gen = 2;
        return dev;
    }

    /**
     * Testable subclass that intercepts {@link #apiRequest} to return a fixed
     * {@link Shelly2GetConfigResult} without making real HTTP calls.
     */
    private static class StubApiClient extends Shelly2ApiClient {
        private final Shelly2GetConfigResult configResult;

        StubApiClient(ShellyApiConfiguration config, Shelly2GetConfigResult configResult) {
            super("test", config, Mockito.mock(HttpClient.class));
            this.configResult = configResult;
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T> T apiRequest(String method, @Nullable Object params, Class<T> classOfT) throws ShellyApiException {
            if (SHELLYRPC_METHOD_GETCONFIG.equals(method)) {
                return (T) configResult;
            }
            throw new ShellyApiException("Unexpected apiRequest in test: " + method);
        }

        ShellyStatusSensor sensorData() {
            return sensorData;
        }
    }

    private static Shelly2GetConfigResult presenceConfig(Gson gson, String presenceJson) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"presence\":"
                + presenceJson + "," + "\"presencezone:200\":{\"id\":200,\"name\":\"Main\",\"enable\":true}}");
    }

    @Test
    void presenceMainZoneFromConfigOverridesDefault() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(),
                presenceConfig(gson, "{\"enable\":true,\"main_zone\":\"presencezone:201\"}"));

        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSPRESENCE, deviceInfo());

        assertThat(profile.presenceMainZoneKey, is("presencezone:201"));
        assertThat(client.sensorData().sensorEnable, is(true));
    }

    @Test
    void presenceConfigWithoutMainZoneKeepsDefaultZone() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), presenceConfig(gson, "{\"enable\":true}"));

        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSPRESENCE, deviceInfo());

        assertThat(profile.presenceMainZoneKey, is("presencezone:200"));
    }

    @Test
    void presenceConfigWithoutEnableKeepsCachedSensorState() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(),
                presenceConfig(gson, "{\"main_zone\":\"presencezone:200\"}"));
        client.sensorData().sensorEnable = true;

        client.getDeviceProfile(THING_TYPE_SHELLYPLUSPRESENCE, deviceInfo());

        assertThat("absent enable must not clear the cached sensor state", client.sensorData().sensorEnable, is(true));
    }

    @Test
    void presenceConfigWithEnableFalseUpdatesCachedSensorState() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), presenceConfig(gson, "{\"enable\":false}"));
        client.sensorData().sensorEnable = true;

        client.getDeviceProfile(THING_TYPE_SHELLYPLUSPRESENCE, deviceInfo());

        assertThat(client.sensorData().sensorEnable, is(false));
    }

    @Test
    void nonPresenceThingTypeIgnoresPresenceConfig() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(),
                presenceConfig(gson, "{\"enable\":true,\"main_zone\":\"presencezone:201\"}"));

        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSSMOKE, deviceInfo());

        assertThat(profile.presenceMainZoneKey, is("presencezone:200"));
        assertThat(client.sensorData().sensorEnable, is(nullValue()));
    }

    @Test
    void discoveryProfileMarkedInitialized() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.initialized, is(true));
    }

    @Test
    void discoverySingleRelayNumMetersFallsBackToRelayCount() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withSwitch0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numRelays, is(1));
        assertThat(profile.numMeters, is(1));
    }

    @Test
    void discoveryTwoRelaysNumMetersFromRelayCount() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withSwitch01(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numRelays, is(2));
        assertThat(profile.numMeters, is(2));
    }

    @Test
    void discoveryNoRelaysNoMetersNumMetersZero() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numRelays, is(0));
        assertThat(profile.numMeters, is(0));
    }

    @Test
    void discoveryPM10PresentNumMetersIsOne() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withPm10(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(1));
    }

    @Test
    void pm1OnlyDeviceHasMeterWithoutRelay() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withPm10(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSPLUGPM, deviceInfo());
        assertThat(profile.hasRelays, is(false));
        assertThat(profile.numRelays, is(0));
        assertThat(profile.numMeters, is(1));
        assertThat(Shelly2ApiRpc.resetCountersMethod(profile), is(SHELLYRPC_METHOD_PM1_RESETCOUNTERS));
    }

    @Test
    void discoveryEm0PresentNumMetersIsThree() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withEm0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(3));
    }

    @Test
    void discoveryEm10AloneNumMetersIsOne() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withEm10Only(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(1));
    }

    @Test
    void discoveryEm10AndEm11NumMetersIsTwo() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withEm10AndEm11(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(2));
    }

    @Test
    void discoveryEm10ToEm12MonophaseNumMetersIsThree() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withEm10ToEm12(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(3));
    }

    @Test
    void discoverySingleDimmerIsDimmerTrue() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER, deviceInfo());
        assertThat(profile.isDimmer, is(true));
        assertThat(Objects.requireNonNull(profile.settings.dimmers).size(), is(1));
        assertThat(Objects.requireNonNull(profile.status.dimmers).size(), is(1));
    }

    @Test
    void discoveryDualDimmerTwoChannels() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight01(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRODIMMER2PM, deviceInfo());
        assertThat(profile.isDimmer, is(true));
        assertThat(Objects.requireNonNull(profile.settings.dimmers).size(), is(2));
        assertThat(Objects.requireNonNull(profile.status.dimmers).size(), is(2));
    }

    @Test
    void discoveryDimmerSettingsPopulatedFromLightConfig() throws ShellyApiException {
        Gson gson = new Gson();
        Shelly2GetConfigResult dc = parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"light:0\":{\"id\":0,\"name\":\"Ceiling\",\"auto_on_delay\":30.0,\"auto_off_delay\":60.0}}");
        StubApiClient client = new StubApiClient(discoveryConfig(), dc);
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER, deviceInfo());
        List<ShellySettingsDimmer> dimmers = Objects.requireNonNull(profile.settings.dimmers);
        assertThat(dimmers.size(), is(1));
        assertThat(dimmers.get(0).name, is("Ceiling"));
        assertThat(dimmers.get(0).autoOn, is(30.0));
        assertThat(dimmers.get(0).autoOff, is(60.0));
    }

    @Test
    void discoveryProDimmer1pmEmetersInitializedFromCapMap() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRODIMMER1PM, deviceInfo());
        assertThat(profile.numMeters, is(1));
        assertThat(Objects.requireNonNull(profile.status.emeters).size(), is(1));
    }

    @ParameterizedTest(name = "{0} → numMeters=1")
    @ValueSource(strings = { SHELLYDT_PLUSDIMMER0110VG3, SHELLYDT_PLUSDIMMER0110VG4 })
    void discoveryPlusDimmer10vPmVariantNumMetersFromDeviceType(String deviceType) throws ShellyApiException {
        // Gen3/Gen4 PM variants (S3DM-0010WW / S4DM-0010WW) meter light:0 with no pm1:0 component;
        // shellyplus10v carries no capability-map override since it's shared with the non-PM Gen2 SKU
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER10V, deviceInfo(deviceType));
        assertThat("deviceType=" + deviceType, profile.numMeters, is(1));
    }

    @ParameterizedTest(name = "{0} → numMeters=0")
    @ValueSource(strings = { SHELLYDT_PLUSDIMMER10V, SHELLYDT_PLUSDIMMER10V_2 })
    void discoveryPlusDimmer10vNonPmGen2VariantNumMetersZero(String deviceType) throws ShellyApiException {
        // Gen2 Plus 0-10V has no power metering at all — must not regress to the PM-variant branch
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER10V, deviceInfo(deviceType));
        assertThat("deviceType=" + deviceType, profile.numMeters, is(0));
    }

    @ParameterizedTest(name = "{0} → numMeters={1}")
    @CsvSource({
            // Only types present in THING_TYPE_CAP_NUM_METERS — IDs from ShellyDevices ThingTypeUID definitions
            "shellypro3em,       3", "shellyplus3em63,    3", "shellyproem50,      2", "shellyem3,          3",
            "shellypro2,         0", "shellypro3,         0", "shellyplus1l,       0", "shellyplus2l,       0",
            "shellyprodimmer1pm, 1", "shellyprodm2pm, 2", "shellyprodimmer10v, 1" })
    void discoveryNumMetersFromCapabilityMap(String thingTypeId, int expectedNumMeters) throws ShellyApiException {
        ThingTypeUID uid = new ThingTypeUID("shelly", thingTypeId);
        Gson gson = new Gson();
        // No pm10/em0/em10 in config — numMeters must come from the capability map
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(uid, deviceInfo());
        assertThat("thingType=" + thingTypeId, profile.numMeters, is(expectedNumMeters));
    }

    @Test
    void discoveryCapabilityMapTakesPriorityOverPm10() throws ShellyApiException {
        // THING_TYPE_SHELLYPRO3EM maps to 3 meters in the capability map; pm10 would give 1
        Gson gson = new Gson();
        // Fabricate a config with pm10 AND a 3EM type — capability map wins
        Shelly2GetConfigResult dc = parseConfig(gson,
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{}," + "\"pm1:0\":{\"id\":0}}");
        StubApiClient client = new StubApiClient(discoveryConfig(), dc);
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRO3EM, deviceInfo());
        assertThat(profile.numMeters, is(3));
    }

    @Test
    void discoveryRollerNumMetersFromRollerCount() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCover0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.isRoller, is(true));
        assertThat(profile.numRollers, is(1));
        // No pm10/em0/em10 → else branch: roller count
        assertThat(profile.numMeters, is(1));
    }

    @Test
    void discoveryRollerSafetySwitchAndObstructionMapped() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCover0SafetyAndObstruction(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        ShellySettingsRoller roller = Objects.requireNonNull(profile.settings.rollers).get(0);
        assertThat(roller.safetySwitch, is(true));
        assertThat(roller.safetyAction, is("stop"));
        assertThat(roller.obstacleAction, is("stop"));
        assertThat(roller.obstaclePower, is(150));
        assertThat(roller.obstacleDelay, is(2));
    }

    @Test
    void discoveryRollerWithoutSafetySwitchOrObstructionLeavesFieldsNull() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCover0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        ShellySettingsRoller roller = Objects.requireNonNull(profile.settings.rollers).get(0);
        assertThat(roller.safetySwitch, is(nullValue()));
        assertThat(roller.obstacleAction, is(nullValue()));
    }

    @Test
    void discoveryCB0PresentIsCBTrue() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCb0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.isCB, is(true));
    }

    @Test
    void discoveryCB0PresentUsesBreakersettings() throws ShellyApiException {
        // When isCB is true, fillBreakerSettings should populate relays, not fillRelaySettings.
        // The cb:0 entry makes a single "relay" (breaker) appear in the relay list.
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCb0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.isCB, is(true));
        assertThat(profile.numRelays, is(1));
    }

    @Test
    void discoveryCBWithThreeVoltmetersHasOneBreakerAndThreeMeters() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCb0AndVoltmeters(gson, 3));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numRelays, is(1));
        assertThat(profile.numMeters, is(3));
        assertThat(profile.getMeterGroup(0), is("meter1"));
        assertThat(profile.getMeterGroup(2), is("meter3"));
    }

    @Test
    void discoveryCBWithOneVoltmeterUsesUnnumberedMeterGroup() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withCb0AndVoltmeters(gson, 1));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.numMeters, is(1));
        assertThat(profile.getMeterGroup(0), is("meter"));
    }

    @Test
    void discoveryDevInfoArgumentPopulatesProfileDevice() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellySettingsDevice dev = deviceInfo();
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, dev);
        assertThat(profile.device.type, is("SNSW-001P16EU"));
        assertThat(profile.device.hostname, is("shellyplus1pm-aabbcc"));
    }

    @Test
    void discoveryStatusListsSizedToNumMeters() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withSwitch01(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        // Gen2 uses emeters (pre-sized to numMeters); meters is Gen1-only and is never allocated for Gen2
        assertThat(profile.status.emeters.size(), is(profile.numMeters));
        assertThat(profile.status.meters, is(nullValue()));
    }

    @Test
    void discoveryGetDeviceProfileMarksProfileInitialized() throws ShellyApiException {
        // initProfile() populates the profile; getDeviceProfile() is responsible for setting profile.initialized.
        // We test this through the discovery path since initProfile is shared.
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUS1PM, deviceInfo());
        assertThat(profile.initialized, is(true));
    }

    @Test
    void initProfilePreservesEmetersWhenCountUnchanged() throws ShellyApiException {
        // Regression test for the race condition in ShellyBaseHandler.refreshStatus():
        // api.getStatus() populates emeter.totalReturned, then getProfile(refreshSettings=true)
        // calls initProfile() which must NOT reset the list when the meter count is unchanged.
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withEm0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRO3EM, deviceInfo());
        assertThat(profile.status.emeters.size(), is(3));

        // Simulate api.getStatus() populating totalReturned
        profile.status.emeters.get(0).totalReturned = 500.0;
        profile.status.emeters.get(1).totalReturned = 300.0;
        profile.status.emeters.get(2).totalReturned = 200.0;

        client.getDeviceProfile(THING_TYPE_SHELLYPRO3EM, deviceInfo());

        assertThat("phase A totalReturned preserved", profile.status.emeters.get(0).totalReturned, is(500.0));
        assertThat("phase B totalReturned preserved", profile.status.emeters.get(1).totalReturned, is(300.0));
        assertThat("phase C totalReturned preserved", profile.status.emeters.get(2).totalReturned, is(200.0));
    }

    @Test
    void initProfilePreservesRelayIsonWhenCountUnchanged() throws ShellyApiException {
        // Regression test for the disable/enable channel-flip-to-OFF bug: a NotifyStatus event can set
        // ison before initProfile() runs again in the same refreshStatus() cycle (refreshSettings=true).
        // Unconditionally rebuilding the relay list would wipe ison back to null, which then gets
        // flattened to OFF by getOnOff(null) in ShellyComponents.updateRelay().
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withSwitch0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUS1PM, deviceInfo());
        assertThat(profile.status.relays.size(), is(1));

        // Simulate a NotifyStatus event reporting the relay is ON
        profile.status.relays.get(0).ison = true;

        client.getDeviceProfile(THING_TYPE_SHELLYPLUS1PM, deviceInfo());

        assertThat("relay ison preserved across profile refresh", profile.status.relays.get(0).ison, is(true));
    }

    @Test
    void initProfilePreservesDimmerStatusWhenCountUnchanged() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER, deviceInfo());
        var dimmers = Objects.requireNonNull(profile.status.dimmers);
        assertThat(dimmers.size(), is(1));

        dimmers.get(0).brightness = 42;
        dimmers.get(0).ison = true;

        client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER, deviceInfo());

        assertThat("dimmer brightness preserved across profile refresh", dimmers.get(0).brightness, is(42));
        assertThat("dimmer ison preserved across profile refresh", dimmers.get(0).ison, is(true));
    }

    @Test
    void fwVersionFallsBackToVerWhenFwIdHasNoSemver() throws ShellyApiException {
        // Regression test for the Power Strip 4 / EM Mini G4 missing-firmware-channel bug:
        // newer Gen4 app builds report a date/hash-only fw_id (no embedded semver), so
        // extractFwVersion(fw) returns "" and initProfile() must fall back to the "ver" field.
        Gson gson = new Gson();
        ShellySettingsDevice dev = deviceInfo();
        dev.fw = "20250819-150404/ga0def2d";
        dev.ver = "1.7.99-powerstripg4prod1";
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, dev);
        assertThat(profile.fwVersion, is("1.7.99-powerstripg4prod1"));
    }

    @Test
    void fwVersionUsesFwIdWhenItAlreadyHasSemver() throws ShellyApiException {
        // Normal Gen2/3 case: fw_id already embeds a parseable semver — "ver" must not be needed
        Gson gson = new Gson();
        ShellySettingsDevice dev = deviceInfo();
        dev.fw = "20230913-112003/v1.14.0-gcb84623";
        dev.ver = "";
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, dev);
        assertThat(profile.fwVersion, is("1.14.0"));
    }

    @Test
    void plusRgbwPmRgbwProfileIsRGBW2TrueAndInColorTrue() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withRgbw0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSRGBWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(true));
        assertThat(Objects.requireNonNull(profile.settings.lights).size(), is(1));
        assertThat(profile.numMeters, is(1));
        assertThat(profile.getMeterGroup(0), is(CHANNEL_GROUP_METER));
    }

    @Test
    void plusRgbwPmRgbProfileIsRGBW2TrueAndInColorTrue() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withRgb0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSRGBWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(true));
        assertThat(Objects.requireNonNull(profile.settings.lights).size(), is(1));
        assertThat(profile.numMeters, is(1));
    }

    @Test
    void plusRgbwPmLightProfileIsRGBW2TrueAndInColorFalseAndFourChannels() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0To3(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSRGBWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(false));
        assertThat(Objects.requireNonNull(profile.settings.lights).size(), is(4));
        assertThat(profile.numMeters, is(4));
        assertThat(profile.getMeterGroup(0), is(CHANNEL_GROUP_METER + "1"));
        assertThat(profile.getMeterGroup(3), is(CHANNEL_GROUP_METER + "4"));
    }

    @Test
    void emdata0TotalRetKWHDeserializedFromJson() {
        Gson gson = new Gson();
        String json = "{\"a_total_act_ret_energy\":500.0,\"b_total_act_ret_energy\":300.0,\"c_total_act_ret_energy\":200.0,"
                + "\"total_act_ret\":1.5,\"total_act\":5.0}";
        Shelly2DeviceStatusEmData emData = gson.fromJson(json, Shelly2DeviceStatusEmData.class);
        assertNotNull(emData);
        assertThat("total_act_ret maps to totalActiveReturnedEnergySum", emData.totalActiveReturnedEnergySum, is(1.5));
        assertThat("a_total_act_ret_energy maps to totalActiveReturnedEnergyA", emData.totalActiveReturnedEnergyA,
                is(500.0));
        assertThat("b_total_act_ret_energy maps to totalActiveReturnedEnergyB", emData.totalActiveReturnedEnergyB,
                is(300.0));
        assertThat("c_total_act_ret_energy maps to totalActiveReturnedEnergyC", emData.totalActiveReturnedEnergyC,
                is(200.0));
    }

    @Test
    void emdata0TotalRetKWHAbsentInJsonIsNull() {
        Gson gson = new Gson();
        // Simulates a WebSocket NotifyStatus payload where emdata:0 is absent — total_act_ret must be null
        String json = "{\"a_total_act_ret_energy\":500.0,\"total_act\":5.0}";
        Shelly2DeviceStatusEmData emData = gson.fromJson(json, Shelly2DeviceStatusEmData.class);
        assertNotNull(emData);
        assertThat("absent total_act_ret deserializes to null", emData.totalActiveReturnedEnergySum, is(nullValue()));
    }

    @Test
    void emdata0InDeviceStatusResultTotalRetKWHRoundtrip() {
        // Verify total_act_ret survives the double-serialization used in Shelly2ApiRpc.asyncApiRequest()
        // (Gson deserializes result as Object/LinkedTreeMap, then re-serializes to JSON, then re-parses as DTO).
        Gson gson = new Gson();
        String resultJson = "{\"emdata:0\":{\"a_total_act_ret_energy\":500.0,\"b_total_act_ret_energy\":300.0,"
                + "\"c_total_act_ret_energy\":200.0,\"total_act_ret\":1.5,\"total_act\":5.0}}";
        // Simulate the double-serialization: Object → JSON → DTO
        Object raw = gson.fromJson(resultJson, Object.class);
        String reserialised = gson.toJson(raw);
        Shelly2DeviceStatusResult result = Objects
                .requireNonNull(gson.fromJson(reserialised, Shelly2DeviceStatusResult.class));
        Shelly2DeviceStatusEmData emdata0 = result.emdata0;
        assertNotNull(emdata0);
        assertThat(emdata0.totalActiveReturnedEnergySum, is(1.5));
    }

    @Test
    void proRgbwwPmRgbcctProfileIsRGBW2InColorWithBothRgb0AndCct0Metered() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"rgb:0\":{\"id\":0,\"name\":\"rgb\"},\"cct:0\":{\"id\":0}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(true));
        var lightsRgbcct = profile.settings.lights;
        assertNotNull(lightsRgbcct);
        assertThat(lightsRgbcct.size(), is(2));
        assertThat(profile.numMeters, is(2));
        assertThat(profile.getMeterGroup(0), is(CHANNEL_GROUP_METER + "1"));
        assertThat(profile.getMeterGroup(1), is(CHANNEL_GROUP_METER + "2"));
    }

    @Test
    void proRgbwwPmLightProfileFiveChannels() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"light:0\":{\"id\":0},\"light:1\":{\"id\":1},\"light:2\":{\"id\":2},"
                + "\"light:3\":{\"id\":3},\"light:4\":{\"id\":4}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(false));
        var lights5 = profile.settings.lights;
        assertNotNull(lights5);
        assertThat(lights5.size(), is(5));
    }

    @Test
    void proRgbwwPmCctx2ProfileInColorFalseWithTwoIndependentlyMeteredCctChannels() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"cct:0\":{\"id\":0},\"cct:1\":{\"id\":1}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(false));
        var lightsCct = profile.settings.lights;
        assertNotNull(lightsCct);
        assertThat(lightsCct.size(), is(2));
        assertThat(profile.numMeters, is(2));
        assertThat(profile.getMeterGroup(0), is(CHANNEL_GROUP_METER + "1"));
        assertThat(profile.getMeterGroup(1), is(CHANNEL_GROUP_METER + "2"));
    }

    @Test
    void proRgbwwPmRgbx2lightProfileInColorTrueWithThreeIndependentlyMeteredComponents() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"rgb:0\":{\"id\":0},\"light:0\":{\"id\":0},\"light:1\":{\"id\":1}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.isRGBW2, is(true));
        assertThat(profile.inColor, is(true));
        var lightsRgbx2 = profile.settings.lights;
        assertNotNull(lightsRgbx2);
        assertThat(lightsRgbx2.size(), is(3));
        assertThat(profile.numMeters, is(3));
        assertThat(profile.getMeterGroup(0), is(CHANNEL_GROUP_METER + "1"));
        assertThat(profile.getMeterGroup(1), is(CHANNEL_GROUP_METER + "2"));
        assertThat(profile.getMeterGroup(2), is(CHANNEL_GROUP_METER + "3"));
    }

    @Test
    void proRgbwwPmCctx2ProfileUsesPerComponentCtRangeWhenDeviceReportsOne() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"cct:0\":{\"id\":0,\"ct_range\":[2200,4000]},\"cct:1\":{\"id\":1,\"ct_range\":[4000,6000]}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        var lightsCct = profile.settings.lights;
        assertNotNull(lightsCct);
        assertThat(lightsCct.size(), is(2));
        assertThat(profile.getMinTemp(0), is(2200));
        assertThat(profile.getMaxTemp(0), is(4000));
        assertThat(profile.getMinTemp(1), is(4000));
        assertThat(profile.getMaxTemp(1), is(6000));
    }

    @Test
    void dimmerLightInModeDimAndDualDimAreMappedToBtnType() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"light:0\":{\"id\":0,\"in_mode\":\"dim\"},\"light:1\":{\"id\":1,\"in_mode\":\"dual_dim\"}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUSDIMMER, deviceInfo());
        var dimmers = profile.settings.dimmers;
        assertNotNull(dimmers);
        assertThat(dimmers.size(), is(2));
        assertThat(profile.getButtonType(0), is(SHELLY_BTNT_DIM));
        assertThat(profile.getButtonType(1), is(SHELLY_BTNT_DUAL_DIM));
        assertThat(profile.inButtonMode(0), is(true));
        assertThat(profile.inButtonMode(1), is(true));
    }

    @ParameterizedTest
    @MethodSource("provideTestCasesForSwitchInMode")
    void switchInModeIsMappedToBtnType(String inMode, String expectedBtnType, boolean expectedButtonMode)
            throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},\"switch:0\":{\"id\":0,\"in_mode\":\""
                + inMode + "\"}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPLUS1, deviceInfo());
        assertThat(profile.getButtonType(0), is(expectedBtnType));
        assertThat(profile.inButtonMode(0), is(expectedButtonMode));
    }

    private static Stream<Arguments> provideTestCasesForSwitchInMode() {
        return Stream.of( //
                Arguments.of("momentary", SHELLY_BTNT_MOMENTARY, true), //
                Arguments.of("follow", SHELLY_BTNT_EDGE, false), //
                Arguments.of("flip", SHELLY_BTNT_TOGGLE, false), //
                Arguments.of("cycle", SHELLY_BTNT_CYCLE, true), //
                Arguments.of("detached", SHELLY_BTNT_DETACHED, true));
    }

    @Test
    void proRgbwwPmCctInModeDimIsMappedToBtnType() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"cct:0\":{\"id\":0,\"in_mode\":\"dim\"}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.getButtonType(0), is(SHELLY_BTNT_DIM));
    }

    @Test
    void proRgbwwPmCctx2ProfileFallsBackToProfileWideRangeWithoutCtRange() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"cct:0\":{\"id\":0},\"cct:1\":{\"id\":1}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.getMinTemp(0), is(profile.minTemp));
        assertThat(profile.getMaxTemp(0), is(profile.maxTemp));
    }

    @Test
    void proRgbwwPmFiveInputsAreAllCounted() throws ShellyApiException {
        Gson gson = new Gson();
        String json = "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"rgb:0\":{\"id\":0},\"input:0\":{\"id\":0},\"input:1\":{\"id\":1},\"input:2\":{\"id\":2},"
                + "\"input:3\":{\"id\":3},\"input:4\":{\"id\":4}}";
        StubApiClient client = new StubApiClient(discoveryConfig(), parseConfig(gson, json));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYPRORGBWWPM, deviceInfo());
        assertThat(profile.numInputs, is(5));
    }

    private static Shelly2GetConfigResult withLora100(Gson gson, boolean rxEnabled) {
        return parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"lora:100\":{\"id\":100,\"freq\":868000000,\"rx_enable\":" + rxEnabled + "}}");
    }

    @Test
    void discoveryLoraComponentPresentLoraDetected() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLora100(gson, true));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.settings.loraDetected, is(true));
    }

    @Test
    void discoveryNoLoraComponentNotDetected() throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), minimalConfig(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.settings.loraDetected, is(false));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void discoveryLoraRxEnabledFlagMatchesConfig(boolean rxEnabled) throws ShellyApiException {
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLora100(gson, rxEnabled));
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.settings.loraRxEnabled, is(rxEnabled));
    }

    @Test
    void discoveryLoraRxEnableAbsentDefaultsToEnabled() throws ShellyApiException {
        Gson gson = new Gson();
        Shelly2GetConfigResult config = parseConfig(gson,
                "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},\"lora:100\":{\"id\":100,\"freq\":868000000}}");
        StubApiClient client = new StubApiClient(discoveryConfig(), config);
        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());
        assertThat(profile.settings.loraDetected, is(true));
        assertThat(profile.settings.loraRxEnabled, is(true));
    }

    @Test
    void discoveryLoraBandPlanParsedFromConfig() {
        Gson gson = new Gson();
        Shelly2GetConfigResult config = parseConfig(gson, "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"lora:100\":{\"id\":100,\"band_plan\":\"US915\",\"rx_enable\":false}}");
        var lora100 = Objects.requireNonNull(config.lora100);
        assertThat(lora100.bandPlan, is("US915"));
    }

    @ParameterizedTest(name = "{0} → isDimmer+hasRelays=true")
    @CsvSource({ "shellyplusdimmer", "shellypluswdus", "shellyplus10v", "shellyplusdalidimmer", "shellyprodimmer1pm",
            "shellyprodm2pm", "shellyprodimmer10v" })
    void discoveryAllGen2PlusDimmerTypesIsDimmerAndHasRelays(String thingTypeId) throws ShellyApiException {
        ThingTypeUID uid = new ThingTypeUID("shelly", thingTypeId);
        Gson gson = new Gson();
        StubApiClient client = new StubApiClient(discoveryConfig(), withLight0(gson));
        ShellyDeviceProfile profile = client.getDeviceProfile(uid, deviceInfo());
        assertThat("isDimmer for " + thingTypeId, profile.isDimmer, is(true));
        assertThat("hasRelays for " + thingTypeId, profile.hasRelays, is(true));
    }

    @Test
    void twoRelaysReportingOnlySecondInputKeepInputPositions() throws ShellyApiException {
        Shelly2GetConfigResult config = parseConfig(new Gson(), "{\"sys\":{\"device\":{},\"location\":{}},\"wifi\":{},"
                + "\"switch:0\":{\"id\":0,\"in_mode\":\"follow\"},\"switch:1\":{\"id\":1,\"in_mode\":\"follow\"},"
                + "\"input:1\":{\"id\":1,\"type\":\"button\"}}");
        StubApiClient client = new StubApiClient(discoveryConfig(), config);

        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());

        assertThat(profile.numRelays, is(2));
        assertThat(profile.numInputs, is(2));
        assertThat(profile.status.inputs.size(), is(2));
        assertThat(profile.settings.inputs.get(0).btnType, is(nullValue()));
        assertThat(profile.settings.inputs.get(1).btnType, is(SHELLY_BTNT_MOMENTARY));
    }

    @Test
    void relaysWithoutInputComponentsHaveNoInputs() throws ShellyApiException {
        StubApiClient client = new StubApiClient(discoveryConfig(), withSwitch01(new Gson()));

        ShellyDeviceProfile profile = client.getDeviceProfile(THING_TYPE_SHELLYUNKNOWN, deviceInfo());

        assertThat(profile.numInputs, is(0));
    }
}
